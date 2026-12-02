---
name: TeamKB
description: High-density dark graphite workspace unifying split-pane RAG Q&A, multi-column ticket triage, and tabular knowledge base operations.
colors:
  canvas: "#09090b"
  surface-sidebar: "#0f0f12"
  surface-panel: "#141417"
  surface-hover: "#1c1c21"
  surface-active: "#24242b"
  border-subtle: "#1f1f24"
  border-default: "#2c2c34"
  border-strong: "#3f3f4a"
  ink-primary: "#f2f2f5"
  ink-secondary: "#a1a1aa"
  ink-muted: "#71717a"
  action-primary-bg: "#f2f2f5"
  action-primary-hover: "#dcdce2"
  action-primary-ink: "#09090b"
  link-accent: "#3b82f6"
  reply-accent-surface: "#172540"
  reply-accent-border: "#253e6b"
  internal-surface: "#241f14"
  internal-border: "#4a3c1f"
  internal-ink: "#e5c07b"
  status-success: "#22c55e"
  status-success-surface: "#12291c"
  status-success-ink: "#86efac"
  status-danger: "#ef4444"
  status-danger-surface: "#2c1517"
  status-danger-ink: "#fca5a5"
typography:
  headline:
    fontFamily: "Inter, 'Segoe UI', -apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif"
    fontSize: "20px"
    fontWeight: 600
    lineHeight: 1.3
    letterSpacing: "-0.02em"
  title:
    fontFamily: "Inter, 'Segoe UI', -apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif"
    fontSize: "15px"
    fontWeight: 600
    lineHeight: 1.4
    letterSpacing: "-0.01em"
  body:
    fontFamily: "Inter, 'Segoe UI', -apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif"
    fontSize: "14px"
    fontWeight: 400
    lineHeight: 1.6
    letterSpacing: "normal"
  label:
    fontFamily: "Inter, 'Segoe UI', -apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif"
    fontSize: "12px"
    fontWeight: 500
    lineHeight: 1.35
    letterSpacing: "0.01em"
  mono:
    fontFamily: "'JetBrains Mono', 'SF Mono', 'Cascadia Code', Consolas, monospace"
    fontSize: "12px"
    fontWeight: 500
    lineHeight: 1.45
    letterSpacing: "normal"
rounded:
  xs: "4px"
  sm: "6px"
  md: "8px"
  lg: "10px"
  pill: "999px"
spacing:
  xxs: "4px"
  xs: "8px"
  sm: "12px"
  md: "16px"
  lg: "20px"
  xl: "24px"
components:
  button-primary:
    backgroundColor: "{colors.action-primary-bg}"
    textColor: "{colors.action-primary-ink}"
    rounded: "{rounded.sm}"
    padding: "0 14px"
    height: "32px"
  button-primary-hover:
    backgroundColor: "{colors.action-primary-hover}"
    textColor: "{colors.action-primary-ink}"
  button-secondary:
    backgroundColor: "{colors.surface-panel}"
    textColor: "{colors.ink-primary}"
    rounded: "{rounded.sm}"
    padding: "0 12px"
    height: "32px"
  button-ghost:
    backgroundColor: "transparent"
    textColor: "{colors.ink-secondary}"
    rounded: "{rounded.sm}"
    padding: "0 10px"
    height: "32px"
  input-field:
    backgroundColor: "{colors.surface-panel}"
    textColor: "{colors.ink-primary}"
    rounded: "{rounded.sm}"
    padding: "8px 10px"
    height: "36px"
  table-row:
    backgroundColor: "transparent"
    textColor: "{colors.ink-primary}"
    padding: "10px 14px"
    height: "48px"
  note-internal:
    backgroundColor: "{colors.internal-surface}"
    textColor: "{colors.ink-primary}"
    rounded: "{rounded.md}"
    padding: "12px 14px"
  nav-item-active:
    backgroundColor: "{colors.surface-hover}"
    textColor: "{colors.ink-primary}"
    rounded: "{rounded.sm}"
    padding: "0 10px"
    height: "32px"
---

# Design System: TeamKB

## 1. Overview

**Creative North Star: "The Precision Operations Desk"**

TeamKB is a self-hosted team knowledge base and ticket collaboration workspace used by software engineers and operations maintainers sitting at 1440p desktop displays for hours of continuous troubleshooting, document review, and incident handoff. Because this is a pure product register tool, the interface must disappear into the task: earned familiarity, crisp structural density, zero explanatory fluff, and instant visual scannability.

This system synthesizes five proven production references into one unified dark graphite visual architecture:

1. **Master Shell and Surface System (shadcn/ui Dark Dashboard):** Ultra-neutral deep graphite canvas, 1px hairline structural dividers, high-contrast monochrome primary actions (`#f2f2f5` on `#09090b`), crisp pill tabs, and restrained semantic dots.
2. **Split-Pane RAG Workspace (Kotaemon):** Persistent 3-pane Q&A layout with left conversation and knowledge-collection selector, center answer stream, and a collapsible right **Evidence & Document Panel** that displays retrieved sources and renders document content side-by-side without blocking the conversation.
3. **4-Zone Ticket Triage Workbench (Chatwoot):** Dedicated queue list with underline count tabs (`待接单`, `我负责`, `全部`), center conversation thread with centered pill system events and warm sepia-amber Private Notes (`内部备注`), unified `公开回复 | 内部备注` bottom composer, and a right inspector with segmented tabs (`属性 | 知识沉淀`) and collapsible accordion sections.
4. **Compact Related Knowledge Module (Zammad):** Zero-fluff linked and publishable knowledge rows inside the ticket right inspector, pairing compact document titles, inline status tags, and one-click `+ 草稿` / `查看` actions.
5. **Structured Dataset Table (RAGFlow):** High-density tabular document management for knowledge bases with breadcrumb header, single search-and-upload toolbar, sortable status pills (`已解析`, `已向量化`), and inline icon actions instead of verbose stacked cards.

**Easter Egg Preservation:** The existing `AsciiIntro` particle morph animation and `DecryptText` reveal remain intact as a lightweight signature moment, anchored via `data-intro` targets onto the monochrome graphite shell, where `#09090b` canvas and `#f2f2f5` monospace characters harmonize natively.

**Key Characteristics:**
- Achromatic graphite chrome with high-contrast monochrome primary controls; color is reserved exclusively for semantic state, interactive links, and privacy boundaries.
- Multi-pane structural density (3-pane Chat + Evidence, 4-zone Ticket Inbox, full-width Dataset Table) with zero nested card bloat.
- Strict zero-noise copy discipline: 2 to 4 character Chinese labels, tabular numerals for counts and timestamps, and no tutorial paragraphs or English kickers stacked above Chinese headings.
- Zero new UI framework dependencies, zero scroll-area `backdrop-filter`, and composite-only 150ms to 200ms transitions.

## 2. Colors

An ultra-neutral cool-graphite dark ladder anchored by high-contrast monochrome primary actions, reserving chromatic accents strictly for privacy boundaries, operational statuses, and active selections.

### Primary
- **Paper White Action** (`#f2f2f5`, canonical `oklch(0.961 0.004 285.8)`): High-contrast primary CTA background (`+ 新建`, `发送`, `确认解决`, `登录`, `+ 上传文档`) paired with **Obsidian Ink** (`#09090b`). Hover steps down cleanly to **Muted Paper** (`#dcdce2`, `oklch(0.892 0.006 285.8)`).
- **Signal Cobalt** (`#3b82f6`, canonical `oklch(0.623 0.188 259.8)`): Interactive document links, active underline tabs, and keyboard focus rings. Paired with **Deep Slate Blue** (`#172540`, `oklch(0.265 0.065 259.8)`) and border `#253e6b` exclusively for outgoing maintainer replies in ticket threads so requester vs. maintainer turns scan immediately.

### Secondary
- **Sepia Amber Internal** (surface `#241f14` / `oklch(0.245 0.032 82)`, border `#4a3c1f`, ink `#e5c07b`): Exclusive boundary palette for `INTERNAL` ticket notes (Private Notes) and `MAINTAINER_ONLY` knowledge scope badges. Conveys confidentiality through a calm, unmistakable warm tint plus a lock icon rather than loud yellow warning chrome.
- **Emerald Status** (dot `#22c55e` / `oklch(0.723 0.175 149.5)`, surface `#12291c`, ink `#86efac`): Used for `TEAM_ALL` public handbook indicators, `CLOSED` tickets, and `ACTIVE` / `COMPLETED` ingestion badges.
- **Crimson Alert** (dot `#ef4444` / `oklch(0.637 0.208 25.3)`, surface `#2c1517`, ink `#fca5a5`): Reserved for `FAILED` ingestion states, destructive delete hovers, form errors, and `待接管` orphan-assignee alerts.

### Neutral
- **Graphite Canvas** (`#09090b`, `oklch(0.141 0.005 285.8)`): Primary viewport canvas behind main reading streams and tables.
- **Sidebar Slate** (`#0f0f12`, `oklch(0.168 0.006 285.8)`): Left navigation rail, ticket queue pane, and right inspector panels.
- **Elevated Panel** (`#141417`, `oklch(0.193 0.006 285.8)`): Input composers, table headers, secondary buttons, popovers, and modal/drawer bodies.
- **Interactive Hover** (`#1c1c21`, `oklch(0.228 0.008 285.8)`): Row hover fills, segmented control tracks, centered system event pills.
- **Active Selection** (`#24242b`, `oklch(0.265 0.010 285.8)`): Active queue row, selected nav item, pressed button surface.
- **Hairline Borders**: `#1f1f24` for structural pane dividers and table rules; `#2c2c34` for input strokes and button outlines; `#3f3f4a` for hovered borders.
- **Ink Hierarchy**: `#f2f2f5` primary text and headings; `#a1a1aa` secondary labels and nav items; `#71717a` muted timestamps, placeholders, and table headers.

### Named Rules
**The Monochrome Chrome Rule.** Chrome, navigation, and primary buttons remain strictly achromatic graphite and paper white. Chromatic colors appear on less than 8% of any screen and must encode one of four exact meanings: active link/reply (`Signal Cobalt`), maintainer-only privacy (`Sepia Amber`), healthy/public state (`Emerald`), or failure/danger (`Crimson`).

**The Privacy Surface Rule.** Public replies and `INTERNAL` private notes must never rely solely on a small text badge. An `INTERNAL` note always renders on `#241f14` sepia-amber surface with `#4a3c1f` full border and a leading lock icon; switching the composer to `内部备注` immediately tints the composer surface to match.

## 3. Typography

**Primary Sans Font:** `Inter, 'Segoe UI', -apple-system, BlinkMacSystemFont, 'Microsoft YaHei', sans-serif`
**Monospace / Data Font:** `'JetBrains Mono', 'SF Mono', 'Cascadia Code', Consolas, monospace`

**Character:** Single-family utilitarian sans tuned for compact Chinese and English mixed UI at 13px to 14px density, paired with tabular monospace strictly for ticket numbers (`TK-20261202-01`), citation indices (`[01]`), counts, timestamps, versions (`v2`), and Markdown/code blocks.

### Hierarchy
- **Headline** (600, `20px`, `1.3` line-height, `-0.02em`): Empty-state brand mark, login title, and knowledge base detail heading.
- **Title** (600, `15px`, `1.4` line-height, `-0.01em`): Topbar section title (`问答`, `工单`, `知识库`, `搜索`), ticket subject, and drawer headings.
- **Body** (400, `14px`, `1.6` line-height): Chat Markdown prose (capped at `70ch`), ticket descriptions, and comment text.
- **UI Compact** (500, `13px`, `1.4` line-height): Navigation links, queue row titles, table cells, and composer controls.
- **Label / Micro** (500, `12px`, `1.35` line-height): Table column headers, status pills, scope badges, and right-inspector metadata keys.
- **Mono Data** (500, `11.5px` to `12px`, `tabular-nums`): Ticket IDs, queue badge counts, timestamps, file sizes, chunk counts, and code snippets.

### Named Rules
**The Fixed Product Scale Rule.** Never use fluid `clamp()` display typography or oversized SaaS hero headers in workspace views. All view topbars lock to a uniform `48px` height with a `14px` to `15px` semibold title so switching between Chat, Tickets, Knowledge, and Search causes zero vertical layout jump.

**The Zero-Restatement Copy Rule.** Every screen uses concise 2 to 4 character Chinese nouns and verbs (`问答`, `工单`, `知识库`, `搜索`, `接单`, `查看`, `上传`). Never stack English eyebrows above Chinese headings or write tutorial sentences inside empty states and headers.

## 4. Elevation

TeamKB uses **flat tonal layering** separated by crisp `1px` hairline dividers (`#1f1f24`). At rest, no workspace panel, sidebar, queue row, or table casts a drop shadow. Depth comes from stepped graphite luminance (`#09090b` canvas -> `#0f0f12` rail/inspector -> `#141417` composer/header -> `#1c1c21` hover).

### Shadow Vocabulary
- **Floating Popover** (`box-shadow: 0 8px 24px rgba(0, 0, 0, 0.45)`): Dropdowns, autocomplete suggestions, and tooltips floating above workspace panes.
- **Slide-Over Drawer & Dialog** (`box-shadow: 0 16px 48px rgba(0, 0, 0, 0.55)`): Right-aligned drawers (`TicketConfirmModal`, `TicketKnowledgePublishModal`) and confirmation dialogs over a dim `rgba(9, 9, 11, 0.65)` scrim without backdrop blur.

### Named Rules
**The Flat-By-Default Rule.** All docked panes, rows, and inputs are flat with `1px` borders. Shadows appear only on transiently elevated floating layers (dropdowns, drawers, dialogs), and `backdrop-filter: blur()` is prohibited on scrollable regions.

## 5. Components

Consistent, quiet, keyboard-accessible primitives shared across every workspace view. Every interactive element defines default, hover, focus-visible (`2px solid #3b82f6`, `2px` offset), active, disabled, and loading states.

### Buttons
- **Shape:** Crisp small radius (`6px`), compact `32px` standard height (`28px` dense table/toolbar variant, `40px` login/mobile touch target).
- **Primary:** Paper White fill (`#f2f2f5`), Obsidian ink (`#09090b`), `600` weight, `0 14px` padding; hover `#dcdce2`; disabled `#1c1c21` fill with `#71717a` ink.
- **Secondary:** Elevated Panel fill (`#141417`), `1px solid #2c2c34`, `#f2f2f5` ink; hover `#1c1c21` with `#3f3f4a` border.
- **Ghost / Icon:** Transparent fill, `#a1a1aa` ink; hover `#1c1c21` fill and `#f2f2f5` ink (`28px x 28px` square for table row icons).
- **Internal Submit Variant:** Sepia Amber border `#4a3c1f`, surface `#241f14`, ink `#e5c07b` when sending a Private Note.

### Chips and Status Badges
- **Style:** `4px` to `999px` compact pills (`20px` to `22px` height, `11px` font, `500` weight) pairing a `6px` status dot or micro icon with concise 2 to 4 character text.
- **Scope Vocabulary:** `团队手册` (`TEAM_ALL`: `#12291c` bg / `#86efac` ink), `内部笔记` (`MAINTAINER_ONLY`: `#241f14` bg / `#e5c07b` ink + lock icon), `个人私有` (`PRIVATE`: `#1c1c21` bg / `#a1a1aa` ink).
- **Ticket & Ingestion States:** `待接单`, `处理中`, `待确认`, `已关闭`; `入库中`, `已可检索`, `入库失败`, `已删除`.

### Inputs and Composers
- **Style:** `#141417` fill, `1px solid #2c2c34`, `6px` radius, `36px` single-line height (`#71717a` placeholder).
- **Focus:** Border shifts to `#3f3f4a` with clean `2px solid #3b82f6` focus-visible ring.
- **Unified Chat / Ticket Composer:** Single bordered `#141417` container with auto-sizing textarea on top and a `1px solid #1f1f24` footer toolbar below housing segmented controls (`公开回复 | 内部备注` or model/KB pickers) on the left and a right-aligned primary submit button.

### Data Tables (Knowledge Base Documents)
- **Structure (RAGFlow + shadcn/ui style):** Full-width border-collapsed table inside `#09090b` canvas with `#141417` header bar (`12px` `#71717a` labels), `48px` row height, `1px solid #1f1f24` bottom dividers, and `#141417` row hover.
- **Columns:** File Icon + Truncated Name (with title tooltip) | Size (`tabular-nums`) | Upload Time (`tabular-nums`) | Parse Status Pill | Index Status Pill | Compact Icon Actions (`阅读`, `下载`, and role-gated `删除`).
- **Role Guard:** Regular `MEMBER` users see only read and download actions on `TEAM_ALL` knowledge bases; write, upload, edit, and delete controls render only for authorized `MAINTAINER`s or `PRIVATE` owners.

### Navigation and Workspace Layouts
- **Primary Left Rail (`220px` expanded, `56px` collapsed):** `#0f0f12` surface, `1px solid #1f1f24` right border. Top brand row (`TK TeamKB` + collapse button), compact `+ 新建对话` action, flat nav group (`问答`, `工单` with tabular queue badge, `知识库`, `搜索`), scrollable recent conversations list, and bottom user identity footer (`username`, role pill, admin link for `ADMIN`, `开场` replay button, logout).
- **3-Pane Split RAG Chat (Kotaemon pattern):** Left collapsible conversation + KB collection rail (`240px`), center clean reading stream (`1fr`, max `70ch`) + bottom composer, and right collapsible **引用与文档面板** (`360px` to `420px`, auto-opens when clicking any `[01]` citation or source row, renders Markdown/plain document + download button directly side-by-side without a modal overlay).
- **4-Zone Ticket Triage Workbench (Chatwoot + Zammad pattern):** Global rail + `300px` ticket queue (underline count tabs `待接单`, `我负责`, `我提交`, `全部` + dense 3-line rows) + `1fr` conversation thread (top subject bar + single primary action CTA, subtle 4-step progress strip, requester/maintainer message bubbles, centered pill system events, `#241f14` sepia-amber Private Notes, unified `公开回复 | 内部备注` bottom composer) + `288px` right inspector with `属性 | 知识沉淀` segmented tabs, Zammad-style compact `关联引用` & `知识条目` lists, and collapsible `+` accordion sections.
- **Responsive Breakpoints:** `>= 1280px` full multi-pane; `1024px to 1279px` right evidence/inspector collapses into a toggleable slide-over drawer; `< 768px` left rail becomes `MobileDrawer` and list/detail views stack cleanly with a back button.

## 6. Do's and Don'ts

### Do:
- **Do** keep chrome, navigation, and primary actions strictly monochrome graphite (`#09090b` to `#24242b`) and paper white (`#f2f2f5`), letting semantic status dots, links, and privacy surfaces carry all color meaning.
- **Do** render Knowledge Base documents in a scannable, full-width structured table (`48px` rows, tabular metadata, compact icon actions) rather than multi-line cards.
- **Do** display RAG citations and clicked documents in a persistent right split pane alongside the chat thread so users cross-check answers and source manuals simultaneously.
- **Do** differentiate `INTERNAL` ticket notes with the `#241f14` sepia-amber fill, `#4a3c1f` border, lock icon, and matching composer tint, while rendering system audit events as centered `#1c1c21` rounded pills.
- **Do** keep all labels, buttons, tabs, and empty states terse (2 to 4 Chinese characters where possible) and apply `tabular-nums` monospace to every ID, badge count, timestamp, and file size.
- **Do** preserve `AsciiIntro`, `DecryptText`, `data-intro` layout anchors, and all existing M1 to M4 security/concurrency invariants (RBAC, `openRequestSeq`, `draftsByTicketId`, `previewToken`, authenticated Blob download).

### Don't:
- **Don't** use `border-left` or `border-right` greater than `1px` as a colored side-stripe accent on cards, list items, alerts, or notes.
- **Don't** use `background-clip: text` gradient text, neon purple/cyan glows, or decorative `backdrop-filter: blur()` glassmorphism on scrollable panes.
- **Don't** wrap every section in nested rounded cards or identical icon+heading+paragraph card grids where hairline dividers or a data table are cleaner.
- **Don't** place modals in front of users as a first thought for reading citations or previewing documents; use docked split panes or slide-over drawers instead.
- **Don't** add English eyebrows above Chinese titles, explanatory subtitles, or instructional empty-state paragraphs that bloat the workspace.
- **Don't** use em dashes or `--` in UI copy, and never introduce pure `#000000` or `#ffffff`.
