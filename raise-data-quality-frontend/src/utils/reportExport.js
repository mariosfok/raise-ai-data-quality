/**
 * Client-side report export helpers (Markdown and JSON) using browser Blobs.
 */

function downloadFile(filename, content, mimeType) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);

  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();

  URL.revokeObjectURL(url);
}

function baseName(filename) {
  return (filename || 'dataset').replace(/\.csv$/i, '');
}

export function exportAssessmentJson(assessment) {
  if (!assessment) return;
  const content = JSON.stringify(assessment, null, 2);
  downloadFile(
    `${baseName(assessment.filename)}-dq-report.json`,
    content,
    'application/json;charset=utf-8',
  );
}

export function exportAssessmentMarkdown(assessment) {
  if (!assessment) return;

  const lines = [
    `# Data Quality Assessment Report — ${assessment.filename || 'Dataset'}`,
    '',
    `- **Session ID:** \`${assessment.session_id || ''}\``,
    `- **Rows:** ${assessment.row_count ?? 0}`,
    `- **Findings:** ${assessment.findings?.length ?? 0}`,
    `- **Verified:** ${assessment.verification_counts?.verified ?? 0} | **Rows only:** ${assessment.verification_counts?.rows_only ?? 0} | **Unverified:** ${assessment.verification_counts?.unverified ?? 0}`,
    `- **Elapsed:** ${assessment.elapsed_seconds ?? 0}s`,
    '',
    '## Summary',
    assessment.summary || 'No summary provided.',
    '',
    '## Findings',
  ];

  const findings = assessment.findings || [];
  if (findings.length === 0) {
    lines.push('No data quality issues detected.');
  } else {
    for (const f of findings) {
      const title = f.column ? `${f.column} — ${f.issue}` : f.issue;
      lines.push(`### ${f.id}: ${title}`);
      lines.push(`- **Dimension:** ${f.dimension} | **Severity:** ${f.severity} | **Verification:** ${f.verification}`);
      if (f.rows?.length) {
        lines.push(`- **Rows:** ${f.rows.join(', ')}`);
      }
      if (f.evidence?.length) {
        lines.push(`- **Evidence:** ${f.evidence.join(', ')}`);
      }
      if (f.explanation) {
        lines.push(`- **Explanation:** ${f.explanation}`);
      }
      if (f.recommendation) {
        lines.push(`- **Recommendation:** ${f.recommendation}`);
      }
      lines.push('');
    }
  }

  if (assessment.tool_trace?.length) {
    lines.push('## Tool Trace');
    for (const step of assessment.tool_trace) {
      lines.push(
        `${step.step}. \`${step.tool}(${JSON.stringify(step.arguments)})\` — ${step.status} (${step.duration_ms}ms)`,
      );
    }
    lines.push('');
  }

  downloadFile(
    `${baseName(assessment.filename)}-dq-report.md`,
    lines.join('\n'),
    'text/markdown;charset=utf-8',
  );
}
