// Android Vulkan TBDR pass lookahead and statistics (vka_tbdr.h).
// Scans forward in the recorded NVN command stream at rp_begin() to detect:
//   1. Read-only depth/stencil/colour attachments in the current pass -> VK_ATTACHMENT_STORE_OP_NONE
//   2. Attachments provably whole-cleared after the pass before any read -> VK_ATTACHMENT_STORE_OP_DONT_CARE
// All optimizations are guarded by live env toggles (DM_VK_TBDR_*) and a draw-time safety reopen guard.
#include "vka.h"
#include "vka_tbdr.h"
#include "vka_cmdhandle.h"
#include <stdio.h>
#include <string.h>

_Static_assert(VKA_TBDR_STAGE_DRAW_IND == VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT &&
               VKA_TBDR_STAGE_VERTEX_IN == VK_PIPELINE_STAGE_VERTEX_INPUT_BIT &&
               VKA_TBDR_STAGE_EARLY_FRAG == VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT &&
               VKA_TBDR_STAGE_LATE_FRAG == VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT &&
               VKA_TBDR_STAGE_COLOR_OUT == VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT &&
               VKA_TBDR_STAGE_COMPUTE == VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT &&
               VKA_TBDR_STAGE_TRANSFER == VK_PIPELINE_STAGE_TRANSFER_BIT &&
               VKA_TBDR_STAGE_ALL_GRAPHICS == VK_PIPELINE_STAGE_ALL_GRAPHICS_BIT &&
               VKA_TBDR_STAGE_ALL_COMMANDS == VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, "vka_tbdr stage bits");

_Static_assert(VKA_TBDR_ACC_IND_READ == VK_ACCESS_INDIRECT_COMMAND_READ_BIT &&
               VKA_TBDR_ACC_INDEX_READ == VK_ACCESS_INDEX_READ_BIT &&
               VKA_TBDR_ACC_VATTR_READ == VK_ACCESS_VERTEX_ATTRIBUTE_READ_BIT &&
               VKA_TBDR_ACC_UNIFORM_READ == VK_ACCESS_UNIFORM_READ_BIT &&
               VKA_TBDR_ACC_SHADER_READ == VK_ACCESS_SHADER_READ_BIT &&
               VKA_TBDR_ACC_SHADER_WRITE == VK_ACCESS_SHADER_WRITE_BIT &&
               VKA_TBDR_ACC_COLOR_READ == VK_ACCESS_COLOR_ATTACHMENT_READ_BIT &&
               VKA_TBDR_ACC_COLOR_WRITE == VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT &&
               VKA_TBDR_ACC_DS_READ == VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT &&
               VKA_TBDR_ACC_DS_WRITE == VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT &&
               VKA_TBDR_ACC_TRANSFER_READ == VK_ACCESS_TRANSFER_READ_BIT &&
               VKA_TBDR_ACC_TRANSFER_WRITE == VK_ACCESS_TRANSFER_WRITE_BIT &&
               VKA_TBDR_ACC_MEM_READ == VK_ACCESS_MEMORY_READ_BIT &&
               VKA_TBDR_ACC_MEM_WRITE == VK_ACCESS_MEMORY_WRITE_BIT, "vka_tbdr access bits");

// Replay-thread cursor set by vka_exec.c right before vka_draw()
static const uint8_t *g_cur_p;
static const uint8_t *g_cur_ret[17];
static int g_cur_nret;

static vka_tbdr_stats_t g_st, g_st0;

void vka_tbdr_cursor(const uint8_t *p, const uint8_t *const *ret, int nret) {
    g_cur_p = p;
    if (nret < 0) nret = 0;
    if (nret > 16) nret = 16;
    g_cur_nret = nret;
    if (nret && ret) memcpy(g_cur_ret, ret, (size_t)nret * sizeof g_cur_ret[0]);
}

vka_tbdr_stats_t *vka_tbdr_stats_ptr(void) { return &g_st; }

static int view_eq(const view_t *a, const view_t *b) {
    return a->set_levels == b->set_levels && a->set_layers == b->set_layers && a->set_format == b->set_format &&
           (!a->set_levels || (a->base_level == b->base_level && a->nlevels == b->nlevels)) &&
           (!a->set_layers || (a->min_layer == b->min_layer && a->nlayers == b->nlayers)) &&
           (!a->set_format || a->format == b->format);
}

static int rt_eq(const p_set_rt *a, const p_set_rt *b) {
    if (a->n != b->n || a->depth != b->depth || !!a->has_dview != !!b->has_dview ||
        (a->has_dview && !view_eq(&a->dview, &b->dview))) return 0;
    for (int i = 0; i < a->n && i < 8; i++) {
        if (a->color[i] != b->color[i] || !!a->has_cview[i] != !!b->has_cview[i]) return 0;
        if (a->color[i] && a->has_cview[i] && !view_eq(&a->cview[i], &b->cview[i])) return 0;
    }
    return 1;
}

static int tex_view_eq(const tex_t *ta, int hva, const view_t *va, const tex_t *tb, int hvb, const view_t *vb) {
    if (!ta || ta != tb || !!hva != !!hvb) return 0;
    return !hva || view_eq(va, vb);
}

static int op_ends_pass(uint32_t op) {
    switch (op) {
    case OP_DISPATCH: case OP_COPY_B2B: case OP_COPY_B2T: case OP_COPY_T2B: case OP_COPY_T2T:
    case OP_CLEAR_BUF: case OP_CLEAR_TEX: case OP_DLSS: case OP_DRAW_TEX:
    case OP_WAIT_EVENT: case OP_WAIT_SYNC:
        return 1;
    default:
        return 0;
    }
}

static uint8_t chmask_nonzero(uint32_t mask, int ncolor) {
    uint8_t m = 0;
    for (int i = 0; i < ncolor && i < 8; i++) {
        if ((mask >> (4 * i)) & 0xfu) m |= (uint8_t)(1u << i);
    }
    return m;
}

static int sc_covers_tex(const p_scissor *sc, int has_sc, const tex_t *t) {
    if (!t) return 0;
    if (!has_sc) return 1;
    return sc->x <= 0 && sc->y <= 0 && sc->w > 0 && sc->h > 0 &&
           (uint32_t)sc->w >= t->d.width && (uint32_t)sc->h >= t->d.height;
}

// Forward scan from g_cur_p for the render pass opening over (rt, has_rt).
void vka_tbdr_scan(const vka_dstate *d, const p_set_rt *rt, int has_rt, const p_scissor *sc, int has_sc, vka_tbdr_scan_res *out) {
    memset(out, 0, sizeof *out);
    if (!g_cur_p || !has_rt || !rt) return;

    const uint8_t *p = g_cur_p;
    const uint8_t *ret[17];
    int nret = g_cur_nret;
    if (nret) memcpy(ret, g_cur_ret, (size_t)nret * sizeof ret[0]);

    // Lightweight shadow of write-relevant state
    ds_st ds = d->ds;
    uint32_t st_wmask[2] = {d->st_wmask[0], d->st_wmask[1]};
    uint32_t chmask = d->chmask.mask;
    int rast_discard = d->rast_discard;
    int ncolor = rt->n < 8 ? rt->n : 8;
    p_set_rt cur_rt = *rt;
    p_scissor cur_sc = {0};
    int cur_has_sc = has_sc && sc != NULL;
    if (cur_has_sc) cur_sc = *sc;
    int in_pass = 1;

    // Phase 1: scan draws/clears/state inside the current pass (up to 2048 ops).
    // Phase 2: after pass ends, scan up to 128 ops for whole unmasked clears before any possible read.
    int post_ops = 0;
    for (int guard = 0; guard < 2048; guard++) {
        if (vka_cmd_bad(p)) return;
        op_hdr h;
        memcpy(&h, p, sizeof h);
        if (h.size < 8) return;
        const void *a = p + 8;

        if (h.op == OP_END) {
            if (!nret) {
                if (in_pass) out->valid = 1;
                return;
            }
            p = ret[--nret];
            continue;
        }
        if (h.op == OP_JUMP) {
            if (h.size < 16) return;
            memcpy(&p, a, 8);
            continue;
        }
        if (h.op == OP_CALL) {
            if (h.size < 16 || nret >= 16) return;
            ret[nret++] = p + h.size;
            memcpy(&p, a, 8);
            continue;
        }

        if (in_pass) {
            switch (h.op) {
            case OP_DRAW:
            case OP_DRAW_IDX:
                if (!rast_discard) {
                    if (ds.dt && ds.dw) out->writes_d = 1;
                    if (ds.st && (st_wmask[0] || st_wmask[1])) out->writes_s = 1;
                    out->writes_c |= chmask_nonzero(chmask, ncolor);
                }
                break;
            case OP_BIND_STATE: {
                const p_bind_state *b = a;
                if (b->kind == 2) { chmask_st cm; memcpy(&cm, b->bytes, sizeof cm); chmask = cm.mask; }
                else if (b->kind == 5) { memcpy(&ds, b->bytes, sizeof ds); }
                break;
            }
            case OP_STENCIL: {
                const p_stencil *b = a;
                if (b->which == 1) {
                    if (b->face & 1) st_wmask[0] = (uint32_t)b->mask;
                    if (b->face & 2) st_wmask[1] = (uint32_t)b->mask;
                }
                break;
            }
            case OP_RAST_DISCARD:
                rast_discard = ((const p_rast_discard *)a)->on;
                break;
            case OP_CLEAR_DS: {
                const p_clear_ds *c = a;
                if (c->depth_mask) out->writes_d = 1;
                if (c->stencil_mask) out->writes_s = 1;
                break;
            }
            case OP_CLEAR_COLOR: {
                const p_clear_color *c = a;
                if (c->index >= 0 && c->index < 8 && (c->mask & 0xf)) out->writes_c |= (uint8_t)(1u << c->index);
                break;
            }
            case OP_SET_RT: {
                const p_set_rt *nrt = a;
                if (!rt_eq(nrt, rt)) {
                    out->valid = 1;
                    in_pass = 0;
                    cur_rt = *nrt;
                }
                break;
            }
            case OP_SCISSOR:
                cur_sc = *(const p_scissor *)a;
                cur_has_sc = 1;
                break;
            default:
                if (op_ends_pass(h.op)) {
                    out->valid = 1;
                    // Any dispatch/copy/wait could read attachments, so stop Phase 2 immediately
                    return;
                }
                break;
            }
            // Early exit from Phase 1 if everything is already marked written and dead-store scan isn't enabled
            if (out->writes_d && out->writes_s && (out->writes_c == (uint8_t)((1u << ncolor) - 1u)) && !VKA_ENV("DM_VK_TBDR_DEAD_STORE", 1)) {
                out->valid = 1;
                return;
            }
        } else {
            // Phase 2: immediately after the pass ended (via OP_SET_RT to another target).
            // Only mark an attachment dead if we see a whole, unmasked, un-scissored clear on the exact
            // same (tex_t, view) BEFORE any draw, dispatch, copy, or wait that could read it.
            if (!VKA_ENV("DM_VK_TBDR_DEAD_STORE", 1) || ++post_ops > 128) return;
            switch (h.op) {
            case OP_SET_RT:
                cur_rt = *(const p_set_rt *)a;
                break;
            case OP_SCISSOR:
                cur_sc = *(const p_scissor *)a;
                cur_has_sc = 1;
                break;
            case OP_CLEAR_DS: {
                const p_clear_ds *c = a;
                if (tex_view_eq(cur_rt.depth, cur_rt.has_dview, &cur_rt.dview, rt->depth, rt->has_dview, &rt->dview) &&
                    sc_covers_tex(&cur_sc, cur_has_sc, rt->depth)) {
                    if (c->depth_mask) out->dead_d = 1;
                    if ((c->stencil_mask & 0xff) == 0xff) out->dead_s = 1;
                }
                break;
            }
            case OP_CLEAR_COLOR: {
                const p_clear_color *c = a;
                if (c->index >= 0 && c->index < cur_rt.n && c->index < 8 && (c->mask & 0xf) == 0xf) {
                    const tex_t *ct = cur_rt.color[c->index];
                    for (int i = 0; i < ncolor; i++) {
                        if (tex_view_eq(ct, cur_rt.has_cview[c->index], &cur_rt.cview[c->index], rt->color[i], rt->has_cview[i], &rt->cview[i]) &&
                            sc_covers_tex(&cur_sc, cur_has_sc, rt->color[i]))
                            out->dead_c |= (uint8_t)(1u << i);
                    }
                }
                break;
            }
            case OP_DRAW:
            case OP_DRAW_IDX:
            case OP_DRAW_TEX:
            case OP_DISPATCH:
            case OP_COPY_B2B:
            case OP_COPY_B2T:
            case OP_COPY_T2B:
            case OP_COPY_T2T:
            case OP_DLSS:
            case OP_WAIT_EVENT:
            case OP_WAIT_SYNC:
                // Any subsequent GPU consumer could sample/load/copy our attachments: stop Phase 2.
                return;
            default:
                break;
            }
        }
        p += h.size;
    }
    // Hit op cap inside pass: leave out->valid = 0 (conservatively keep STORE_OP_STORE).
}

void vka_tbdr_stats(char *b, size_t n, double frames) {
    vka_tbdr_stats_t d = {
        g_st.ro_depth_none - g_st0.ro_depth_none,
        g_st.ro_stencil_none - g_st0.ro_stencil_none,
        g_st.ro_color_none - g_st0.ro_color_none,
        g_st.dead_store_dc - g_st0.dead_store_dc,
        g_st.bar_narrowed - g_st0.bar_narrowed,
        g_st.bar_elided - g_st0.bar_elided,
        g_st.ub_pre_elided - g_st0.ub_pre_elided,
        g_st.ub_pre_war - g_st0.ub_pre_war,
        g_st.safety_reopens - g_st0.safety_reopens,
    };
    g_st0 = g_st;
    uint64_t tot = d.ro_depth_none + d.ro_stencil_none + d.ro_color_none + d.dead_store_dc +
                   d.bar_narrowed + d.bar_elided + d.ub_pre_elided + d.ub_pre_war + d.safety_reopens;
    if (frames <= 0 || !tot) { if (n) b[0] = 0; return; }
    snprintf(b, n,
             "tbdr per frame: %.1f ro-depth NONE, %.1f ro-stencil NONE, %.1f ro-color NONE, %.1f dead DONT_CARE; "
             "barriers: %.1f rp-end narrowed (%.1f elided), %.1f ub-pre elided (%.1f war-only); %.1f safety reopens",
             d.ro_depth_none / frames, d.ro_stencil_none / frames, d.ro_color_none / frames, d.dead_store_dc / frames,
             d.bar_narrowed / frames, d.bar_elided / frames, d.ub_pre_elided / frames, d.ub_pre_war / frames,
             d.safety_reopens / frames);
}
