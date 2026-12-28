// Unit tests for Android Vulkan TBDR decision logic (vka_tbdr.h): store-op selection,
// safety reopen guard, pass-end barrier narrowing/elision, and UB pre-flush barrier folding.
#include <assert.h>
#include <stdio.h>
#include "../../gfx/vk_android/vka_tbdr.h"

static void test_ds_store_op(void) {
    // No attachment -> STORE (unused)
    assert(vka_tbdr_ds_store_op(0, 0, 0, 1, 0, 0, 1, 1) == VKA_TBDR_STORE_STORE);
    // Read-only depth/stencil (no clear, scan valid, no writes) -> NONE
    assert(vka_tbdr_ds_store_op(1, 0, 0, 1, 0, 0, 1, 1) == VKA_TBDR_STORE_NONE);
    // Disabled via toggle -> STORE
    assert(vka_tbdr_ds_store_op(1, 0, 0, 1, 0, 0, 0, 1) == VKA_TBDR_STORE_STORE);
    // Load clear or late clear -> STORE (unless dead after)
    assert(vka_tbdr_ds_store_op(1, 1, 0, 1, 0, 0, 1, 1) == VKA_TBDR_STORE_STORE);
    assert(vka_tbdr_ds_store_op(1, 0, 1, 1, 0, 0, 1, 1) == VKA_TBDR_STORE_STORE);
    // Scan invalid -> conservatively STORE
    assert(vka_tbdr_ds_store_op(1, 0, 0, 0, 0, 0, 1, 1) == VKA_TBDR_STORE_STORE);
    // Written -> STORE
    assert(vka_tbdr_ds_store_op(1, 0, 0, 1, 1, 0, 1, 1) == VKA_TBDR_STORE_STORE);
    // Provably dead after pass -> DONT_CARE even if written or cleared
    assert(vka_tbdr_ds_store_op(1, 1, 0, 1, 1, 1, 1, 1) == VKA_TBDR_STORE_DONT_CARE);
    assert(vka_tbdr_ds_store_op(1, 0, 0, 1, 1, 1, 1, 0) == VKA_TBDR_STORE_STORE);
}

static void test_color_store_op(void) {
    // Existing image-store-only DONT_CARE is always preserved
    assert(vka_tbdr_color_store_op(1, 0, 0, 1, 1, 1, 0, 1, 1) == VKA_TBDR_STORE_DONT_CARE);
    // Read-only colour -> NONE
    assert(vka_tbdr_color_store_op(1, 0, 0, 0, 1, 0, 0, 1, 1) == VKA_TBDR_STORE_NONE);
    // Provably dead colour -> DONT_CARE
    assert(vka_tbdr_color_store_op(1, 1, 0, 0, 1, 1, 1, 1, 1) == VKA_TBDR_STORE_DONT_CARE);
    // Written colour -> STORE
    assert(vka_tbdr_color_store_op(1, 0, 0, 0, 1, 1, 0, 1, 1) == VKA_TBDR_STORE_STORE);
}

static void test_safety_reopen(void) {
    assert(vka_tbdr_need_reopen(0, 0, 0, 1, 1, 0xff) == 0);
    assert(vka_tbdr_need_reopen(1, 0, 0, 0, 1, 0xff) == 0);
    assert(vka_tbdr_need_reopen(1, 0, 0, 1, 0, 0) == 1);
    assert(vka_tbdr_need_reopen(0, 1, 0, 0, 1, 0) == 1);
    assert(vka_tbdr_need_reopen(0, 0, 0x04, 0, 0, 0x02) == 0);
    assert(vka_tbdr_need_reopen(0, 0, 0x04, 0, 0, 0x04) == 1);
}

static void test_rp_end_bar(void) {
    uint32_t s = 0, a = 0, ds = 0, da = 0; int narrowed = 0;
    // Depth-only pass with depth written: no COLOR_ATTACHMENT_OUTPUT / COLOR_WRITE in src or dst
    assert(vka_tbdr_rp_end_bar(0, 1, 1, 0, 0, 1, 1, &s, &a, &ds, &da, &narrowed) == 1);
    assert(narrowed == 1);
    assert((s & VKA_TBDR_STAGE_COLOR_OUT) == 0 && (a & VKA_TBDR_ACC_COLOR_WRITE) == 0);
    assert((da & (VKA_TBDR_ACC_COLOR_READ | VKA_TBDR_ACC_COLOR_WRITE)) == 0);
    assert((da & (VKA_TBDR_ACC_DS_READ | VKA_TBDR_ACC_DS_WRITE)) == (VKA_TBDR_ACC_DS_READ | VKA_TBDR_ACC_DS_WRITE));
    assert(s == (VKA_TBDR_STAGE_EARLY_FRAG | VKA_TBDR_STAGE_LATE_FRAG) && a == VKA_TBDR_ACC_DS_WRITE);

    // Colour pass with read-only depth (!dwrote): no EARLY/LATE_FRAG or DS in src or dst
    assert(vka_tbdr_rp_end_bar(1, 1, 0, 0, 0, 1, 1, &s, &a, &ds, &da, &narrowed) == 1);
    assert(narrowed == 1);
    assert(s == VKA_TBDR_STAGE_COLOR_OUT && a == VKA_TBDR_ACC_COLOR_WRITE);
    assert((da & (VKA_TBDR_ACC_DS_READ | VKA_TBDR_ACC_DS_WRITE)) == 0);
    assert((da & (VKA_TBDR_ACC_COLOR_READ | VKA_TBDR_ACC_COLOR_WRITE)) == (VKA_TBDR_ACC_COLOR_READ | VKA_TBDR_ACC_COLOR_WRITE));

    // Read-only pass with no writes and no UB flush: barrier completely elided
    assert(vka_tbdr_rp_end_bar(0, 1, 0, 0, 0, 1, 1, &s, &a, &ds, &da, &narrowed) == 0);
    assert(narrowed == 1 && s == 0 && a == 0);

    // Read-only pass with pending UB flush: emits ALL_GRAPHICS execution barrier (acc=0)
    assert(vka_tbdr_rp_end_bar(0, 1, 0, 0, 1, 1, 1, &s, &a, &ds, &da, &narrowed) == 1);
    assert(s == VKA_TBDR_STAGE_ALL_GRAPHICS && a == 0 && da == VKA_TBDR_ACC_TRANSFER_WRITE);

    // Colour pass with pending UB flush: folds ALL_GRAPHICS into src stage, keeping only COLOR_WRITE access
    assert(vka_tbdr_rp_end_bar(1, 1, 0, 0, 1, 1, 1, &s, &a, &ds, &da, &narrowed) == 1);
    assert(s == (VKA_TBDR_STAGE_COLOR_OUT | VKA_TBDR_STAGE_ALL_GRAPHICS) && a == VKA_TBDR_ACC_COLOR_WRITE);
    assert((da & VKA_TBDR_ACC_TRANSFER_WRITE) != 0 && (da & VKA_TBDR_ACC_DS_WRITE) == 0);

    // Toggle off (tbdr_bar=0): preserves legacy stages and MEM_READ|MEM_WRITE
    assert(vka_tbdr_rp_end_bar(0, 1, 0, 0, 0, 0, 1, &s, &a, &ds, &da, &narrowed) == 1);
    assert(narrowed == 0 && da == (VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE));
    assert((s & VKA_TBDR_STAGE_COLOR_OUT) && (s & VKA_TBDR_STAGE_EARLY_FRAG));
}

static void test_ub_post_bar(void) {
    uint32_t ds = 0, da = 0;
    vka_tbdr_ub_post_bar(1, &ds, &da);
    assert((da & (VKA_TBDR_ACC_COLOR_READ | VKA_TBDR_ACC_COLOR_WRITE | VKA_TBDR_ACC_DS_READ | VKA_TBDR_ACC_DS_WRITE)) == 0);
    assert((da & VKA_TBDR_ACC_UNIFORM_READ) && (da & VKA_TBDR_ACC_SHADER_READ) && (da & VKA_TBDR_ACC_VATTR_READ));
    vka_tbdr_ub_post_bar(0, &ds, &da);
    assert(ds == VKA_TBDR_STAGE_ALL_COMMANDS && da == (VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE));
}

static void test_ub_pre_bar(void) {
    uint32_t ps = 0, pa = 0, ds = 0, da = 0; int war = 0;
    // Called from vka_rp_end after rp_end emitted ALL_GRAPHICS -> ALL_COMMANDS: elided!
    assert(vka_tbdr_ub_pre_bar(1, 1, 1, &ps, &pa, &ds, &da, &war) == 0);
    // Called outside pass: WAR-only (srcAccess=0, dstAccess=0)
    assert(vka_tbdr_ub_pre_bar(0, 0, 1, &ps, &pa, &ds, &da, &war) == 1);
    assert(war == 1 && ps == VKA_TBDR_STAGE_ALL_COMMANDS && pa == 0 && ds == VKA_TBDR_STAGE_TRANSFER && da == 0);
    // Toggle off: legacy full barrier
    assert(vka_tbdr_ub_pre_bar(1, 1, 0, &ps, &pa, &ds, &da, &war) == 1);
    assert(war == 0 && ps == VKA_TBDR_STAGE_ALL_COMMANDS && pa == (VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE));
}

int main(void) {
    test_ds_store_op();
    test_color_store_op();
    test_safety_reopen();
    test_rp_end_bar();
    test_ub_pre_bar();
    test_ub_post_bar();
    puts("t_android_tbdr: ok");
    return 0;
}
