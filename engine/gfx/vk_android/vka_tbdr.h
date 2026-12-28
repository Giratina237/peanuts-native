// Android Vulkan TBDR (GMEM) and sync/barrier optimizations: pure decision logic, free of Vulkan so host unit tests
// (engine/host/tests/t_android_tbdr.c) can check every case under ASan/UBSan.
#ifndef VKA_TBDR_H
#define VKA_TBDR_H
#include <stdint.h>

// Mirrored Vulkan stage / access / store-op constants (checked with _Static_assert in vka_tbdr.c)
enum {
    VKA_TBDR_STAGE_DRAW_IND     = 0x00000002u,   // VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT
    VKA_TBDR_STAGE_VERTEX_IN    = 0x00000004u,   // VK_PIPELINE_STAGE_VERTEX_INPUT_BIT
    VKA_TBDR_STAGE_EARLY_FRAG   = 0x00000100u,   // VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT
    VKA_TBDR_STAGE_LATE_FRAG    = 0x00000200u,   // VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT
    VKA_TBDR_STAGE_COLOR_OUT    = 0x00000400u,   // VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT
    VKA_TBDR_STAGE_COMPUTE      = 0x00000800u,   // VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT
    VKA_TBDR_STAGE_TRANSFER     = 0x00001000u,   // VK_PIPELINE_STAGE_TRANSFER_BIT
    VKA_TBDR_STAGE_ALL_GRAPHICS = 0x00008000u,   // VK_PIPELINE_STAGE_ALL_GRAPHICS_BIT
    VKA_TBDR_STAGE_ALL_COMMANDS = 0x00010000u,   // VK_PIPELINE_STAGE_ALL_COMMANDS_BIT

    VKA_TBDR_ACC_IND_READ       = 0x00000001u,   // VK_ACCESS_INDIRECT_COMMAND_READ_BIT
    VKA_TBDR_ACC_INDEX_READ     = 0x00000002u,   // VK_ACCESS_INDEX_READ_BIT
    VKA_TBDR_ACC_VATTR_READ     = 0x00000004u,   // VK_ACCESS_VERTEX_ATTRIBUTE_READ_BIT
    VKA_TBDR_ACC_UNIFORM_READ   = 0x00000008u,   // VK_ACCESS_UNIFORM_READ_BIT
    VKA_TBDR_ACC_SHADER_READ    = 0x00000020u,   // VK_ACCESS_SHADER_READ_BIT
    VKA_TBDR_ACC_SHADER_WRITE   = 0x00000040u,   // VK_ACCESS_SHADER_WRITE_BIT
    VKA_TBDR_ACC_COLOR_READ     = 0x00000080u,   // VK_ACCESS_COLOR_ATTACHMENT_READ_BIT
    VKA_TBDR_ACC_COLOR_WRITE    = 0x00000100u,   // VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT
    VKA_TBDR_ACC_DS_READ        = 0x00000200u,   // VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT
    VKA_TBDR_ACC_DS_WRITE       = 0x00000400u,   // VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT
    VKA_TBDR_ACC_TRANSFER_READ  = 0x00000800u,   // VK_ACCESS_TRANSFER_READ_BIT
    VKA_TBDR_ACC_TRANSFER_WRITE = 0x00001000u,   // VK_ACCESS_TRANSFER_WRITE_BIT
    VKA_TBDR_ACC_MEM_READ       = 0x00008000u,   // VK_ACCESS_MEMORY_READ_BIT
    VKA_TBDR_ACC_MEM_WRITE      = 0x00010000u,   // VK_ACCESS_MEMORY_WRITE_BIT
};

enum {
    VKA_TBDR_STORE_STORE = 0,       // VK_ATTACHMENT_STORE_OP_STORE
    VKA_TBDR_STORE_DONT_CARE = 1,   // VK_ATTACHMENT_STORE_OP_DONT_CARE
    VKA_TBDR_STORE_NONE = 2,        // VK_ATTACHMENT_STORE_OP_NONE
};

typedef struct {
    int valid;             // 1: forward scan completed cleanly to pass end (results authoritative for read-only detection)
    int writes_d;          // 1: at least one draw or clear in this pass writes depth
    int writes_s;          // 1: at least one draw or clear in this pass writes stencil
    uint8_t writes_c;      // bit i: at least one draw or clear in this pass writes colour attachment i
    int dead_d;            // 1: depth is provably whole-cleared after this pass before any possible read
    int dead_s;            // 1: stencil is provably whole-cleared after this pass before any possible read
    uint8_t dead_c;        // bit i: colour attachment i is provably whole-cleared after this pass before any possible read
} vka_tbdr_scan_res;

typedef struct {
    uint64_t ro_depth_none;
    uint64_t ro_stencil_none;
    uint64_t ro_color_none;
    uint64_t dead_store_dc;
    uint64_t bar_narrowed;
    uint64_t bar_elided;
    uint64_t ub_pre_elided;
    uint64_t ub_pre_war;
    uint64_t safety_reopens;
} vka_tbdr_stats_t;

// Decide storeOp for depth or stencil attachment at rp_begin.
// - dead_after: provably whole-cleared before any read -> DONT_CARE (saves store BW even if written)
// - read-only (!load_is_clear && !late_clear && scan_valid && !scan_writes) -> NONE (preserves memory, zero store BW)
static inline int vka_tbdr_ds_store_op(int has_att, int load_is_clear, int late_clear, int scan_valid, int scan_writes, int dead_after, int ro_on, int dead_on) {
    if (!has_att) return VKA_TBDR_STORE_STORE;
    if (dead_on && dead_after) return VKA_TBDR_STORE_DONT_CARE;
    if (ro_on && !load_is_clear && !late_clear && scan_valid && !scan_writes) return VKA_TBDR_STORE_NONE;
    return VKA_TBDR_STORE_STORE;
}

// Decide storeOp for colour attachment i at rp_begin (after existing image-only DONT_CARE check).
static inline int vka_tbdr_color_store_op(int has_att, int load_is_clear, int late_clear, int img_only_dc, int scan_valid, int scan_writes, int dead_after, int ro_on, int dead_on) {
    if (!has_att) return VKA_TBDR_STORE_STORE;
    if (img_only_dc) return VKA_TBDR_STORE_DONT_CARE;
    if (dead_on && dead_after) return VKA_TBDR_STORE_DONT_CARE;
    if (ro_on && !load_is_clear && !late_clear && scan_valid && !scan_writes) return VKA_TBDR_STORE_NONE;
    return VKA_TBDR_STORE_STORE;
}

// Safety guard: 1 if an open pass with STORE_OP_NONE on an attachment must end before a draw/clear that writes it.
static inline int vka_tbdr_need_reopen(int d_store_none, int s_store_none, uint8_t c_ro_none, int draw_writes_d, int draw_writes_s, uint8_t draw_writes_c) {
    if (d_store_none && draw_writes_d) return 1;
    if (s_store_none && draw_writes_s) return 1;
    if (c_ro_none & draw_writes_c) return 1;
    return 0;
}

// Compute minimal pass-end barrier (vka_rp_end) src & dst stage/access masks.
// Scopes both src and dst to only the CCU halves (color vs depth/stencil) actually written, avoiding spurious
// CCU_CLEAN/CCU_INVALIDATE on the unwritten half (Turnip flushes CCU before any CCU invalidate).
// Returns 1 if a barrier must be emitted, 0 if completely elided (no writes and no pending UB flush).
static inline int vka_tbdr_rp_end_bar(int has_color_store, int has_ds, int dwrote, int swrite, int has_ub_flush, int tbdr_bar, int tbdr_ub_bar,
                                      uint32_t *src_stage, uint32_t *src_acc, uint32_t *dst_stage, uint32_t *dst_acc, int *narrowed) {
    uint32_t s = 0, a = 0;
    uint32_t ds = VKA_TBDR_STAGE_ALL_COMMANDS;
    uint32_t da = VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE;
    *narrowed = 0;
    if (!tbdr_bar) {
        s = VKA_TBDR_STAGE_COLOR_OUT;
        a = VKA_TBDR_ACC_COLOR_WRITE;
        if (has_ds) { s |= VKA_TBDR_STAGE_EARLY_FRAG | VKA_TBDR_STAGE_LATE_FRAG; a |= VKA_TBDR_ACC_DS_WRITE; }
        if (swrite) { s |= VKA_TBDR_STAGE_ALL_GRAPHICS; a |= VKA_TBDR_ACC_SHADER_WRITE; }
        if (has_ub_flush && tbdr_ub_bar) s |= VKA_TBDR_STAGE_ALL_GRAPHICS;
        *src_stage = s; *src_acc = a; *dst_stage = ds; *dst_acc = da;
        return 1;
    }
    if (has_color_store) { s |= VKA_TBDR_STAGE_COLOR_OUT; a |= VKA_TBDR_ACC_COLOR_WRITE; }
    if (has_ds && dwrote) { s |= VKA_TBDR_STAGE_EARLY_FRAG | VKA_TBDR_STAGE_LATE_FRAG; a |= VKA_TBDR_ACC_DS_WRITE; }
    if (swrite) { s |= VKA_TBDR_STAGE_ALL_GRAPHICS; a |= VKA_TBDR_ACC_SHADER_WRITE; }
    if (!has_color_store || (has_ds && !dwrote)) *narrowed = 1;
    if (!swrite) {
        // Only invalidate the CCU half that was actually written (color vs depth/stencil) plus shader/transfer readers
        da = 0;
        if (has_color_store) da |= VKA_TBDR_ACC_COLOR_READ | VKA_TBDR_ACC_COLOR_WRITE | VKA_TBDR_ACC_SHADER_READ | VKA_TBDR_ACC_TRANSFER_READ;
        if (has_ds && dwrote) da |= VKA_TBDR_ACC_DS_READ | VKA_TBDR_ACC_DS_WRITE | VKA_TBDR_ACC_SHADER_READ | VKA_TBDR_ACC_TRANSFER_READ;
        if (has_ub_flush && tbdr_ub_bar) da |= VKA_TBDR_ACC_TRANSFER_WRITE;
    }
    if (has_ub_flush && tbdr_ub_bar) {
        // Fold WAR execution dependency (graphics UBO/VB/IB reads -> transfer write) into the pass-end barrier
        s |= VKA_TBDR_STAGE_ALL_GRAPHICS;
    }
    *src_stage = s; *src_acc = a; *dst_stage = ds; *dst_acc = da;
    return s != 0;
}

// Compute post-copy barrier for ub_flush().
// ub_flush() only writes guest RAM buffers (never color/depth attachments), so excluding COLOR_ATTACHMENT and
// DEPTH_STENCIL_ATTACHMENT from dst avoids spurious Turnip CCU flushes/invalidates on every deferred UB flush.
static inline void vka_tbdr_ub_post_bar(int tbdr_ub_bar, uint32_t *dst_stage, uint32_t *dst_acc) {
    if (!tbdr_ub_bar) {
        *dst_stage = VKA_TBDR_STAGE_ALL_COMMANDS;
        *dst_acc = VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE;
        return;
    }
    *dst_stage = VKA_TBDR_STAGE_DRAW_IND | VKA_TBDR_STAGE_VERTEX_IN | VKA_TBDR_STAGE_ALL_GRAPHICS |
                 VKA_TBDR_STAGE_COMPUTE | VKA_TBDR_STAGE_TRANSFER;
    *dst_acc = VKA_TBDR_ACC_IND_READ | VKA_TBDR_ACC_INDEX_READ | VKA_TBDR_ACC_VATTR_READ |
               VKA_TBDR_ACC_UNIFORM_READ | VKA_TBDR_ACC_SHADER_READ | VKA_TBDR_ACC_SHADER_WRITE |
               VKA_TBDR_ACC_TRANSFER_READ | VKA_TBDR_ACC_TRANSFER_WRITE;
}

// Compute pre-copy barrier for ub_flush().
// - from_rp_end: 1 when called directly from vka_rp_end()
// - rp_emitted_bar: 1 when vka_rp_end() emitted a barrier to ALL_COMMANDS with ALL_GRAPHICS in src
// - tbdr_ub_bar: DM_VK_TBDR_UB_BAR (default 1)
// Returns 1 if a barrier must be emitted before vkCmdCopyBuffer, 0 if elided (already covered by rp_end).
static inline int vka_tbdr_ub_pre_bar(int from_rp_end, int rp_emitted_bar, int tbdr_ub_bar,
                                      uint32_t *src_stage, uint32_t *src_acc, uint32_t *dst_stage, uint32_t *dst_acc, int *is_war_only) {
    *is_war_only = 0;
    if (!tbdr_ub_bar) {
        *src_stage = VKA_TBDR_STAGE_ALL_COMMANDS;
        *src_acc = VKA_TBDR_ACC_MEM_READ | VKA_TBDR_ACC_MEM_WRITE;
        *dst_stage = VKA_TBDR_STAGE_TRANSFER;
        *dst_acc = VKA_TBDR_ACC_TRANSFER_WRITE;
        return 1;
    }
    if (from_rp_end && rp_emitted_bar) return 0;   // already synchronized by vka_rp_end's ALL_GRAPHICS -> ALL_COMMANDS barrier
    // Pure WAR execution dependency: prior writes were already flushed at rp_end / disp_settle / copy end;
    // only prior reads need to finish before vkCmdCopyBuffer overwrites the UBO range (srcAccess=0, dstAccess=0).
    *src_stage = from_rp_end ? VKA_TBDR_STAGE_ALL_GRAPHICS : VKA_TBDR_STAGE_ALL_COMMANDS;
    *src_acc = 0;
    *dst_stage = VKA_TBDR_STAGE_TRANSFER;
    *dst_acc = 0;
    *is_war_only = 1;
    return 1;
}

#endif
