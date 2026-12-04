# OrderFlow Enterprise Design System

The console uses a navy workspace frame, off-white work area, white panels, and blue action accents. Information density stays consistent across operations, finance, and administration.

## Color and typography

| Role | Light | Dark |
| --- | --- | --- |
| Workspace background | `#f5f7fb` | `#101a2b` |
| Panel surface | `#ffffff` | `#162134` |
| Primary text | `#142137` | `#eaf1fc` |
| Secondary text | `#506079` | `#a4b5cf` |
| Accent text | `#245bc7` | `#a1bfff` |
| Panel border | `#dee4ed` | `#2d3d55` |
| Sidebar | `#101d32` | `#0c1729` |

Typography uses the installed system sans stack. Page titles scale from 24 to 32 px. Tabular numbers align quantities, money, and latency. Identifiers use the monospace stack where they help operators compare records. Panels use 10 px radii and compact spacing without decorative gradients.

Theme preferences support system, light, and dark. The console stores only `orderflow.theme` in browser storage. The shell toggle is available across roles. Settings includes the device preference option.

## Components

- **Navigation** uses an authenticated, role-filtered sidebar on desktop and a keyboard-dismissible drawer below 1,024 px. The shell includes a skip link, route title, search, theme access, and account actions.
- **Headers and panels** pair one page title with a short purpose statement, breadcrumbs, and relevant actions. Panels align chart labels, metrics, and affordances consistently.
- **Tables and filters** keep a visible record identifier, clear column headings, tabular numeric alignment, and keyboard access to the scroll region. Large tables scroll within the workspace on narrow devices. Ledger controls support server-side filters, sorting, pagination, column choices, and scope-labelled export.
- **Forms and dialogs** distinguish primary, secondary, and destructive actions. Label controls explicitly. Use the shared native dialog for modal focus, cancellation, and focus restoration. Confirmation summaries describe the action and target.
- **Status and feedback** pair colors with text. Skeletons communicate loading. Empty states explain the absence of records, and error states offer retry where available. Offline feedback warns when previously loaded values can be stale.
- **Motion** uses short state transitions and honors reduced-motion preferences. Timelines and workflow diagrams show recorded steps and timestamps.

## Layout examples

- [Desktop operations overview](screenshots/phase08-overview-desktop.png)
- [Tablet payments ledger](screenshots/phase08-payments-tablet.png)
- [Mobile dark overview](screenshots/phase08-overview-mobile.png)
