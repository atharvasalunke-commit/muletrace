> Colours were brightened on 30 Dec (violet accent, blue victim, orange mules, purple cash
> out). Where the hex values below differ, `static/styles.css` is current.

# MuleTrace — `DESIGN.md`

> **Status:** Design ruleset only — **do not generate or edit UI until approved.**
> Every future change to MuleTrace's web UI must follow the rules in this file.

---

## 1. Repository Audit (Verified 30 Dec 2026)

This repository is **not** a Next.js / React / Tailwind / `shadcn/ui` project.

| Item Checked | Result |
|---|---|
| `package.json` | **Does not exist** (zero Node/npm build pipeline) |
| `tailwind.config.*` / `postcss.config.*` | **Does not exist** (zero Tailwind; do **not** add Tailwind CDN) |
| `globals.css` | **Does not exist** — global styles live at [`backend/src/main/resources/static/styles.css`](backend/src/main/resources/static/styles.css) |
| `components.json` / `shadcn/ui` | **Does not exist** (do **not** invent `@/components/ui/*` imports) |
| Frontend stack | **Spring Boot `4.2.1` (Java 25)** serving plain static HTML/CSS/JS + **Cytoscape.js `3.30.4`** (CDN) |
| Backend metadata | [`backend/pom.xml`](backend/pom.xml) (Spring Data JPA, Flyway, Validation, WebMVC, Security, Redis) |
| Project & pitch rules | [`AGENTS.md`](AGENTS.md), [`docs/design.md`](docs/design.md), [`README.md`](README.md) |

### Audited Frontend Files (3 existing UI modules)
1. [`backend/src/main/resources/static/index.html`](backend/src/main/resources/static/index.html) — shell markup: top bar, Analyst Sign In / Create Account modal (`#login-modal`), Release modal (`#release-modal`), rollout bar (`.ops-bar`), KPI strip (`.kpis`), Cytoscape transfer graph (`#cy`), Case Details (`#cases-list`, `#case-detail`, `#account-filters`), and 6-tab bottom operations console (`#tab-transfers`, `#tab-approvals`, `#tab-allowlist`, `#tab-import`, `#tab-db`, `#tab-audit`).
2. [`backend/src/main/resources/static/styles.css`](backend/src/main/resources/static/styles.css) — 932-line CSS design token sheet and component styles (currently imports `Inter` and falls back to `system-ui`, which **must be replaced** on redesign per Section 2).
3. [`backend/src/main/resources/static/app.js`](backend/src/main/resources/static/app.js) — 1,493-line vanilla JS controller handling HTTP Basic auth in memory, 2-second polling, Cytoscape graph layouts (`renderGraph`), KPI conservation checks (`renderKpis`), Maker-Checker modals, allowlist, LLM/CSV importer, and live DB inspector.

> If we ever decide to build a separate React/Next.js + Tailwind + `shadcn/ui` site, pause and get explicit approval first (per `AGENTS.md`: do not add unapproved libraries, frameworks, or services).

---

## 2. Typography

### Approved Font Stack (Google Fonts)
- **Display (`--font-display`):** **`Bricolage Grotesque`** (`200..800`) — distinctive geometric character for headlines, wordmark, hero titles, and monumental KPI figures.
- **Body (`--font-body`):** **`Manrope`** (`200..800`) — crisp financial legibility with real variable weight extremes (`200` vs `800`).
- **Mono (`--font-mono`):** **`JetBrains Mono`** (`400..700`, `font-variant-numeric: tabular-nums`) — currency amounts (`₹`), transaction IDs, risk scores, timestamps, SQL previews, and CSV editor.

### Strictly Banned Fonts (NEVER use)
- `Inter`
- `Roboto`
- `Open Sans`
- `Arial`
- `system-ui`
- *(Also avoid `-apple-system`, `Segoe UI`, and `Helvetica` as named picks; end font stacks with bare `sans-serif` or `monospace` only.)*

```css
--font-display: "Bricolage Grotesque", sans-serif;
--font-body: "Manrope", sans-serif;
--font-mono: "JetBrains Mono", monospace;
```

### Type Scale (3× Jumps + Weight Extremes)
Pair **ultra-light `200`** against **extra-bold `800`** instead of flat `400/500/600` hierarchies.

| Token | Size | Weight | Line Height | Jump vs Body/Meta | Usage |
|---|---:|---:|---:|---:|---|
| `--text-hero` | `clamp(48px, 6vw, 72px)` | `800` | `0.98` | `3.5×–4.5×` | Editorial hero lockup / primary headline (tracking `-0.04em`) |
| `--text-kpi` | `42px`–`48px` | `800` | `1.0` | `3×–3.5×` | Primary saved/held money figure (`tabular-nums`) |
| `--text-section` | `36px` | `200` / `800` | `1.08` | `3×` vs micro | Major section titles & active Case ID (`Case #2`) |
| `--text-lead` | `16px` | `200`–`300` | `1.55` | baseline | Editorial lead copy, empty states, hero sub-copy |
| `--text-body` | `14px` | `400`–`500` | `1.45` | baseline | Table cells, inputs, modal copy, buttons |
| `--text-micro` | `12px` | `200` (prose) / `700` (caps) | `1.35` | floor | Eyebrows, badges, table headers, timestamps (minimum `12px`; only Cytoscape canvas labels may go smaller) |

*Rule:* Never use timid `1.5×` jumps (`14px → 21px`) for display hierarchy. Pair `12px` tracked labels directly against `36px+` numerals, and `16px` weight-`200` leads directly against `48px+` weight-`800` headlines.

---

## 3. Color System (One Dominant + One Accent)

**Theme:** Warm White & Beige Editorial Ledger — luminous porcelain-white and sand-beige surfaces with rich espresso ink and **one** warm copper-amber accent.

```css
:root {
  color-scheme: light;

  /* DOMINANT — Warm White & Sand Beige Field */
  --color-bg:             #FAF7F2; /* warm alabaster canvas */
  --color-surface-1:      #FFFFFF; /* pure white ledger sheets & panels */
  --color-surface-2:      #F2ECE1; /* warm sand beige (command bar, headers, active pills) */
  --color-surface-hover:  #EAE2D3; /* deeper linen beige hover */
  --color-border:         #DED4C3; /* crisp warm stone hairline */
  --color-border-hair:    rgba(28, 25, 23, 0.11);
  --color-text:           #1C1917; /* deep espresso-charcoal ink */
  --color-text-secondary: #575049; /* warm umber secondary text */
  --color-text-muted:     #7A7065; /* accessible muted taupe */

  /* ACCENT (THE ONLY BRAND ACCENT) — Burnt Amber / Copper */
  --color-accent:         #B45309;
  --color-accent-deep:    #92400E;
  --color-accent-soft:    #D97706;
  --color-accent-ink:     #FFFDF9;
  --color-accent-wash:    rgba(180, 83, 9, 0.085);
  --color-accent-line:    rgba(180, 83, 9, 0.36);

  /* STRICT SEMANTIC STATE TOKENS (data integrity only — NEVER decorative) */
  --state-danger:         #B42318; /* FROZEN / BLOCKED / lost funds only */
  --state-danger-wash:    rgba(180, 35, 24, 0.08);
  --state-safe:           #067647; /* HELD / SAVED / RELEASED / ACTIVE / OK only */
  --state-safe-wash:      rgba(6, 118, 71, 0.08);
}
```

### Color Rules
- **ONE dominant palette (Warm White & Beige) + ONE accent (Burnt Amber `#B45309`).** No decorative blue + amber + purple + green rainbow strips.
- **BANNED:** Purple or indigo gradients on white (and neon/glassmorphism glows anywhere).
- **High contrast on light:** Body text (`#1C1917`) and secondary copy (`#575049`) stay strictly accessible on `#FFFFFF`, `#FAF7F2`, and `#F2ECE1`.
- **Semantic tokens (`--state-danger`, `--state-safe`) are reserved strictly for live banking state** (frozen/blocked/withdrawn vs. held/released/conservation verified) — never for decoration, marketing icons, or background washes.

---

## 4. Spacing Rhythm (Strict 8px Grid)

Every margin, padding, gap, section break, and dot-grid cell snaps to **8px**:

```css
--space-1:  8px;
--space-2:  16px;
--space-3:  24px;
--space-4:  32px;
--space-6:  48px;
--space-8:  64px;
--space-12: 96px;
--space-half: 4px; /* micro exception ONLY: inside compact badges/pills & 1px hairlines */
```

- **Layout rhythm:** Max canvas width `1440px`, outer horizontal gutter `24px` (`--space-3`) on desktop / `16px` (`--space-2`) on mobile.
- **Depth rule:** Separate surfaces using `1px` crisp borders (`--color-border`) and value steps (`--color-bg` → `--color-surface-1` → `--color-surface-2`), **not** drop shadows.
- **Border radius:** Crisp architectural corners (`2px`–`6px` max; full pill `999px` only for tiny status indicators). No puffy `16px`–`24px` rounded card bloat.

---

## 5. Components & Reuse Map

There is **no `shadcn/ui`** in this repo. Reuse these **existing primitives** from `backend/src/main/resources/static/` instead of hand-rolling duplicates:

### Markup / CSS Primitives (`index.html` + `styles.css`)
| Primitive | Selector / ID | Location | Reuse For |
|---|---|---|---|
| Top Command Bar | `.topbar`, `.brand`, `.controls`, `.poll-pill` | `index.html:14–36` | App navigation, `SIMULATED DATA` badge, live status |
| Rollout & Infra Bar | `.ops-bar`, `.rollout-group`, `.infra-pills` | `index.html:124–138` | `SHADOW` / `COPILOT` / `AUTO_HOLD` + Redis pill |
| Panel Frame | `.panel`, `.panel-head`, `.panel-sub` | `styles.css:281–308` | Graph, Case Details, Bottom Console containers |
| Button Set | `.btn`, `.btn-secondary`, `.btn-danger`, `.btn-confirm`, `.btn-ghost`, `.btn-icon`, `.btn-release`, `.btn-sm` | `styles.css:131–186` | All actions (restyle colors/radius to match Section 3–4) |
| Segmented Switch | `.segmented`, `.seg-btn` | `styles.css:315–338` | Graph toggle, rollout mode, `Sign In` / `Create Account` tabs |
| Filter / Console Tabs | `.filter-tabs`, `.filter-tab`, `.tab-count`, `.console-tabs` | `styles.css:555–591` | Account classification & 6-tab operations console |
| Status Badges | `.badge`, `.badge-*` | `styles.css:189–215` | `SIMULATED DATA`, `OPEN`, `FROZEN`, `BLOCKED`, `MULE`, `SHADOW_ALERT`, `PENDING_APPROVAL` |
| Data Tables | `.bordered-table`, `.table-wrap`, `.mini-table`, `.feed-table` | `styles.css:626–670` | Case accounts, live transfers, approvals, allowlist, audit log, SQL preview |
| Modal Shell | `.modal-backdrop`, `.modal-card`, `.modal-head`, `.modal-body`, `.modal-actions` | `styles.css:445–502` | `#login-modal` and `#release-modal` |
| Notification Toast | `.toast`, `.toast-ok`, `.toast-error` | `styles.css:719–736` | Bottom-left action feedback (never bottom-right over table actions) |
| Network Canvas | `.graph-stage`, `#cy`, `.legend` | `index.html:201–215` | Live Cytoscape.js `3.30.4` transfer graph |

### JS Helpers & Renderers (`app.js`)
Reuse directly — never duplicate API calls, formatting, or polling state:
- **Core utilities:** `apiFetch(path, options)`, `formatINR(value)`, `formatTime(iso)`, `showToast(message, kind)`, `setPollStatus(mode, text)`
- **Auth & modals:** `setAuthTab`, `fillDemoRole`, `openLoginModal`, `closeLoginModal`, `syncUserUI`, `openReleaseModal`, `closeReleaseModal`
- **Graph & panels:** `initGraph`, `buildNodeRole`, `renderGraph`, `renderKpis`, `renderCasesList`, `renderCaseDetail`, `renderConsoleTabs`, `renderFeed`, `renderApprovals`, `renderAllowlist`, `renderAudit`
- **Actions:** `pollOnce`, `confirmRelease`, `decideApproval`, `setRolloutMode`, `approveHold`, `addAllowlist`, `removeAllowlist`, `parseImportText`, `streamParsedTransfers`, `refreshDbOverview`, `queryDbTable`, `testAuditTrigger`, `testExternalDb`, `replayIbmCluster`, `handleStart`, `handleScam`, `handleReset`, `handleReport`

---

## 6. Motion & Cursor-Reactive Background System

Motion must feel like a **precision financial radar / forensic ledger**, never flashy gaming effects.

### A. Cursor-Moving Background Effect (Interactive Spotlight + Subtle Drift)
- **Single fixed ambient layer** behind the UI (`position: fixed; inset: 0; z-index: 0; pointer-events: none;`).
- **Dot/ledger matrix base:** `1px` crisp dots on an `8px × 3 = 24px` grid (`--color-border-hair`).
- **Cursor-tracked radial spotlight:** One `pointermove` listener throttled via `requestAnimationFrame` with gentle inertia (`lerp` `0.12`) updating `--cursor-x` and `--cursor-y`:
  - Renders a soft warm beige-to-copper wash over `#FAF7F2`: `radial-gradient(560px circle at var(--cursor-x) var(--cursor-y), rgba(180, 83, 9, 0.075), rgba(226, 214, 194, 0.20) 38%, transparent 70%)`.
  - Optionally reveals slightly crisper warm-copper dots inside the cursor radius over the `24px` stone dot grid (`rgba(122, 112, 101, 0.22)`) using CSS `mask-image: radial-gradient(320px circle at var(--cursor-x) var(--cursor-y), #000, transparent 72%)` — crisp, paper-tactile, zero blur cost!
  - Optional subtle background parallax (`translate3d` clamped to `±6px` max) so the ledger grid breathes gently with cursor movement.
- **Rim-lit interactive panels:** Hovering white panels illuminates only the `1px` border near the pointer in warm burnt amber (`#B45309`) — no glowing drop shadows.
- **Input safety:** Disable cursor tracking on touch / coarse pointers (`@media (hover: hover) and (pointer: fine)`), and smoothly fade spotlight out on `pointerleave`.

### B. Moving Effects (Page & Data Motion)
- **Entrance choreography:** One-time staggered reveal on initial load (`opacity: 0 → 1`, `translate3d(0, 14px, 0) → 0`, `420ms cubic-bezier(0.22, 1, 0.36, 1)`, `48ms` stagger between major bands). Never re-trigger entrance animations on the 2-second poll refresh.
- **Animated money-trail flow:** Active Cytoscape / SVG trace edges animate a directional dashed pulse (`line-dash-offset` / `stroke-dashoffset`) from `Victim → Suspect → Mules` against a clean `#FAF7F2` dot-grid canvas so judges immediately *see* money moving along the trail.
- **Fresh-row ledger flash:** Newly arrived transactions in `#feed-body` get a single `900ms` warm beige/amber tint fade (`rgba(180, 83, 9, 0.12) → transparent`).
- **KPI figure tick:** When held/source/withdrawn values change, apply a brief `240ms` crisp opacity/vertical tick (using `tabular-nums` so layout width never shifts).
- **Live radar dot:** Slow `2s` opacity/scale ring pulse on the `Live · 2s` indicator and active `FROZEN` suspect ring in the graph.

### C. Performance & Accessibility Guardrails
- Animate **only** compositor-friendly properties: `transform`, `opacity`, `background-position`, `mask-position`, `stroke-dashoffset`. Never animate `width`, `height`, `top`, `left`, or `filter: blur(...)`.
- Cap continuous ambient layers to **1** background layer + the active graph canvas.
- **Mandatory reduced-motion override:**
  ```css
  @media (prefers-reduced-motion: reduce) {
    *, *::before, *::after {
      animation-duration: 0.01ms !important;
      animation-iteration-count: 1 !important;
      transition-duration: 0.01ms !important;
    }
    .cursor-bg-layer { display: none; }
  }
  ```

---

## 7. Strictly Forbidden Patterns

1. **Three rounded cards in a row** — use an asymmetric split, single full-width hairline ledger strip separated by `1px` vertical dividers, or a `7:5` / `8:4` grid.
2. **Centered-everything heroes** — heroes and headers must be left-aligned and asymmetric (headline + concise lead left; live graph preview, metric strip, or interactive trace right).
3. **`0.1`-opacity drop shadows on everything** — flat tonal surfaces + `1px` hairline borders only; reserve elevation shadows strictly for floating modals and toasts.
4. **Banned fonts** (`Inter`, `Roboto`, `Open Sans`, `Arial`, `system-ui`).
5. **Purple or indigo gradients on white** (or multi-color neon SaaS glows).
6. **Timid `1.5×` type scale or single-weight (`400/500/600`) typography.**
7. **Unapproved stack additions** (Tailwind CDN, npm build, React/Next.js migration, fake `shadcn/ui` imports).
8. **Hiding truthfulness cues:** never remove the `SIMULATED DATA` badge and never claim `xgb-1` detects the demo scam (the velocity rule decides; `xgb-1` is called and logged).
9. **Continuous distracting jitter** during the 2-second poll cycle or missing `prefers-reduced-motion` fallback.

---

## 8. Before Editing Any UI
1. Confirm changes stay inside `backend/src/main/resources/static/` (Sanil's owned folder per `AGENTS.md`).
2. Keep every existing element `id` and `data-*` hook used by `app.js` intact so live RBAC, Maker-Checker, allowlists, rollout modes, LLM CSV importer, and DB inspector keep working with zero regressions.
3. Verify visually in desktop (`1440px`) and laptop (`1024px`) viewports with **0 console errors**, working cursor spotlight, and clean `prefers-reduced-motion` behavior.
