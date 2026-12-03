import { useMemo, useState } from 'react';

const SEVERITY_RANK = { high: 3, medium: 2, low: 1 };

export default function DatasetPreviewTable({
  preview,
  findings = [],
  focusedFinding = null,
  onClearFocus,
}) {
  const [onlyIssueRows, setOnlyIssueRows] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [collapsed, setCollapsed] = useState(false);

  // Build fast lookup maps:
  // 1. cellIssues: "rowNumber|columnName" -> array of findings on that cell
  // 2. issueRows: Set of rowNumbers that have at least one finding
  const { cellIssues, issueRows } = useMemo(() => {
    const map = new Map();
    const rowSet = new Set();

    for (const f of findings) {
      if (!Array.isArray(f.rows)) continue;
      for (const rowNum of f.rows) {
        rowSet.add(rowNum);
        if (f.column) {
          const key = `${rowNum}|${f.column}`;
          if (!map.has(key)) {
            map.set(key, []);
          }
          map.get(key).push(f);
        }
      }
    }

    return { cellIssues: map, issueRows: rowSet };
  }, [findings]);

  const focusedRowSet = useMemo(() => {
    if (!focusedFinding?.rows?.length) return null;
    return new Set(focusedFinding.rows);
  }, [focusedFinding]);

  const visibleRows = useMemo(() => {
    if (!preview?.rows) return [];
    const q = searchQuery.trim().toLowerCase();
    return preview.rows.filter((row) => {
      if (focusedRowSet && !focusedRowSet.has(row.rowNumber)) return false;
      if (!focusedRowSet && onlyIssueRows && !issueRows.has(row.rowNumber)) return false;
      if (!q) return true;
      if (String(row.rowNumber).includes(q)) return true;
      return row.values.some((v) => String(v ?? '').toLowerCase().includes(q));
    });
  }, [preview, onlyIssueRows, issueRows, searchQuery, focusedRowSet]);

  if (!preview || !preview.columns?.length) {
    return null;
  }

  function highestSeverity(list) {
    return list.reduce(
      (best, item) =>
        (SEVERITY_RANK[item.severity] || 0) > (SEVERITY_RANK[best] || 0)
          ? item.severity
          : best,
      'low',
    );
  }

  return (
    <section className="agent-card agent-preview-card" id="dataset-preview-section">
      <div className="preview-toolbar">
        <div className="preview-title-group">
          <div className="preview-heading-row">
            <h2>Dataset Preview</h2>
            <span className="preview-count-badge">
              {visibleRows.length} / {preview.totalRows} rows
            </span>
          </div>
          <p className="agent-muted">
            {focusedFinding
              ? `Inspecting ${focusedFinding.id} (${focusedFinding.column || 'dataset'}): ${focusedFinding.issue}`
              : issueRows.size > 0
                ? `${issueRows.size} row(s) flagged — hover highlighted cells for finding details.`
                : 'Streamed preview from stored CSV (1-based row numbers).'}
          </p>
        </div>

        <div className="preview-controls">
          {focusedFinding && (
            <button
              type="button"
              className="preview-filter-pill active"
              onClick={onClearFocus}
            >
              Clear {focusedFinding.id} focus &times;
            </button>
          )}

          {!collapsed && !focusedFinding && (
            <input
              type="search"
              className="preview-search-input"
              placeholder="Filter rows..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              aria-label="Filter preview rows"
            />
          )}

          {!collapsed && !focusedFinding && issueRows.size > 0 && (
            <button
              type="button"
              className={`preview-filter-pill ${onlyIssueRows ? 'active' : ''}`}
              onClick={() => setOnlyIssueRows((prev) => !prev)}
            >
              Issues only ({issueRows.size})
            </button>
          )}

          <button
            type="button"
            className="ghost-button"
            onClick={() => setCollapsed((prev) => !prev)}
          >
            {collapsed ? 'Expand' : 'Collapse'}
          </button>
        </div>
      </div>

      {!collapsed && (
        <div className="agent-table-wrapper">
          <table className="agent-preview-table">
            <thead>
              <tr>
                <th className="agent-row-num-col">#</th>
                {preview.columns.map((col) => (
                  <th
                    key={col}
                    className={
                      focusedFinding?.column === col ? 'preview-col-focused' : ''
                    }
                  >
                    {col}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {visibleRows.length === 0 ? (
                <tr>
                  <td
                    colSpan={preview.columns.length + 1}
                    className="preview-empty-row"
                  >
                    No rows match the current filter.
                  </td>
                </tr>
              ) : (
                visibleRows.map((row) => {
                  const rowHasIssue = issueRows.has(row.rowNumber);
                  return (
                    <tr
                      key={row.rowNumber}
                      className={rowHasIssue ? 'agent-row-flagged' : ''}
                    >
                      <td className="agent-row-num-col">{row.rowNumber}</td>
                      {preview.columns.map((col, colIdx) => {
                        const rawVal = row.values[colIdx] ?? '';
                        const issues = cellIssues.get(`${row.rowNumber}|${col}`);
                        const severityClass = issues
                          ? `cell-issue-${highestSeverity(issues)}`
                          : '';
                        const tooltip = issues
                          ? issues
                              .map(
                                (item) =>
                                  `${item.id} [${item.severity}] ${item.issue}: ${item.explanation}`,
                              )
                              .join('\n')
                          : undefined;

                        return (
                          <td
                            key={col}
                            className={severityClass}
                            title={tooltip}
                          >
                            {rawVal === '' ? (
                              <span className="agent-empty-cell">empty</span>
                            ) : (
                              rawVal
                            )}
                          </td>
                        );
                      })}
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
