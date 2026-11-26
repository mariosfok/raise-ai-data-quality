import { useMemo, useState } from 'react';

const SEVERITY_RANK = { high: 3, medium: 2, low: 1 };

export default function DatasetPreviewTable({ preview, findings = [] }) {
  const [onlyIssueRows, setOnlyIssueRows] = useState(false);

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

  if (!preview || !preview.columns?.length) {
    return null;
  }

  const visibleRows = onlyIssueRows
    ? preview.rows.filter((row) => issueRows.has(row.rowNumber))
    : preview.rows;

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
    <section className="agent-card">
      <div className="agent-card-header">
        <div>
          <h2>Dataset Preview</h2>
          <p className="agent-muted">
            Showing {visibleRows.length} of {preview.returnedRows} loaded rows
            {preview.totalRows > preview.returnedRows
              ? ` (total in file: ${preview.totalRows})`
              : ''}.
            {issueRows.size > 0
              ? ' Highlighted cells mark issues detected by the AI Agent — hover for details.'
              : ''}
          </p>
        </div>

        {issueRows.size > 0 && (
          <label className="agent-checkbox">
            <input
              type="checkbox"
              checked={onlyIssueRows}
              onChange={(e) => setOnlyIssueRows(e.target.checked)}
            />
            Only rows with issues ({issueRows.size})
          </label>
        )}
      </div>

      <div className="agent-table-wrapper">
        <table className="agent-preview-table">
          <thead>
            <tr>
              <th className="agent-row-num-col">#</th>
              {preview.columns.map((col) => (
                <th key={col}>{col}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {visibleRows.length === 0 ? (
              <tr>
                <td colSpan={preview.columns.length + 1} className="agent-muted">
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
    </section>
  );
}
