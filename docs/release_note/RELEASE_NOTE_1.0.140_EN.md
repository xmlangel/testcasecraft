# Release Note - v1.0.140

## [1.0.140] - 2026-12-02

Written: 2026-12-02 21:51 KST

This release fixes contrast, focus, responsive layout and localization issues found in the UI/UX design review, and corrects counts on project cards and the plan selection tree that did not match the actual data. Page headers, refresh buttons and empty states now look the same on every screen, and the left menu collapse button has moved to the top.

### Highlights

#### Readable colors and focus indicator

- The light-mode primary color is now dark teal (#0E7490), raising contrast against white to 5.4:1. Dark mode keeps the light teal.
- Button backgrounds are darker so white text reaches at least 4.5:1 contrast, and secondary text, avatar and chip text, and chart legend text are darker.
- Elements focused with the keyboard show a 2px outline.
- Pretendard is the Korean fallback font.

#### Narrow screens

- Below 1024px wide, the left menu and the top menu collapse into hamburger buttons.
- Below 768px wide, the test case screen switches to one pane.
- Fixed truncated titles in the plan and execution lists.

#### Localization and accessibility

- Status values such as INPROGRESS and ACTIVE, and upper-case button labels, are shown as translated text.
- Dates are shown as `YYYY-MM-DD HH:mm` in the browser time zone.
- The browser tab title changes per screen.
- Icon-only buttons have a name (aria-label) and a tooltip.

#### Counts match the data

- The test case count on project cards no longer includes folders (for example, 834 → 775).
- In the tree used to pick cases for a plan, a folder's check state is computed from its child cases.

#### Test plans and test executions

- Clicking a plan opens a read view first; click Edit to change it.
- Deleting an execution is in each item's More (⋮) menu. The confirmation dialog is unchanged.
- The execution detail table has adjusted column widths, folder rows and result text, and the filters are reduced to one layer.
- The test execution description field shows four lines and can be resized by dragging its bottom-right corner. The height you set stays while you type.

#### Consistent page headers, refresh buttons and empty states

- Dashboard, Test Results, Automation Tests, RAG Documents and Requirements share one header layout, and the title matches the left menu label.
- Refresh is a single icon button on every screen.
- On Automation Tests, the floating + button is gone and the upload button sits in the header. When no agent is connected, the header shows that status with a grey dot.
- Empty charts, the "no plan selected" hint, the spreadsheet and other places use the same empty-state display.
- The spreadsheet toolbar fits on one line, and import and export are in one menu. Long cells show up to three lines, with the full text in a tooltip.
- Toggle labels on the RAG screen no longer wrap.
- The dashboard item in the top menu is renamed "All Projects Dashboard" to tell it apart from the project dashboard.

#### Collapsing the left menu

- The collapse button for the left menu moved from the bottom of the menu to the top, level with the collapse button of the test case list pane.
- When the menu is collapsed, hovering an icon shows the menu name as a tooltip.

### Upgrade notes

- No database schema or configuration changes.
- Some Korean translations are replaced when the server starts. "테스트 케이스" becomes "테스트케이스", "테스트실행" and "테스트결과" get a space, and the status "진행중" becomes "진행 중", including in production databases.
- Users whose profile time zone is the default UTC see dates in the browser time zone. Users who chose UTC on purpose see the same, because the two cannot be told apart.
- New translation keys for the new labels are added automatically at server start if they are missing.

### Related issues

- ICT-505 (ICT-509 to ICT-514), ICT-515, ICT-516
