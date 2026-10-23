import { useState } from 'react'
import { Link } from 'react-router-dom'
import { askEvidenceQuestion, listEvidenceQueryExamples } from '../api/endpoints'
import type { EvidenceQueryAnswer, EvidenceQueryRow } from '../api/types'
import { useAsync } from '../hooks/useAsync'
import { DataTable, ErrorNote, Section, StatusPill } from './ui'

/** The demo runbook's step-7 questions: shown when the server's /examples list is not available. */
export const DEMO_QUESTIONS = [
  'Which Reusable Controls are common across DPSC and PCI DSS?',
  'Which Mobile Banking controls are not implemented?',
  'Show controls with insufficient evidence',
  'Which controls were rejected by the auditor?',
  'Show NetBanking DPSC evidence',
  'Show evidence collected against DPSC this month',
  'What evidence is missing for NetBanking?',
  'Which evidence has an integrity mismatch?',
  'Show evidence that is not verified',
]

function when(iso?: string | null) {
  return iso ? new Date(iso).toLocaleString() : '—'
}

/**
 * Governed evidence questions: a fixed catalogue of question types answered from persisted ECS data only.
 * Nothing is executed against source systems; the answer is a template over the rows shown, each traceable to
 * its evidence, version and hash. Not a chat: no history is kept.
 */
export function EvidenceAskPanel() {
  const examples = useAsync(() => listEvidenceQueryExamples(), [])
  const [question, setQuestion] = useState('')
  const [result, setResult] = useState<EvidenceQueryAnswer>()
  const [error, setError] = useState<string>()
  const [busy, setBusy] = useState(false)

  const chips = (examples.data ?? []).length > 0
    ? (examples.data ?? [])
    : DEMO_QUESTIONS.map((question) => ({ question, title: 'Example question' }))

  async function ask(q: string) {
    setQuestion(q)
    setBusy(true)
    setError(undefined)
    try {
      setResult(await askEvidenceQuestion(q))
    } catch (e) {
      setResult(undefined)
      setError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Section
      title="Governed evidence questions"
      actions={
        <button disabled={busy || !question.trim()} onClick={() => void ask(question)}>
          {busy ? 'Asking…' : 'Ask governed question'}
        </button>
      }
    >
      <p className="muted" role="note">
        Read-only. Answers come from persisted evidence, reusable-control assessments and review states; nothing is
        run against source systems. <strong>DEMO / MOCK – NOT PRODUCTION EVIDENCE</strong> is labelled where it applies.
      </p>
      <label style={{ display: 'block' }}>
        Governed question
        <input
          aria-label="Governed question"
          value={question}
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && question.trim()) void ask(question)
          }}
          placeholder="e.g. Which Mobile Banking controls are not implemented?"
          style={{ width: '100%' }}
        />
      </label>
      <div className="filter-row">
        {chips.map((ex) => (
          <button key={ex.question} type="button" className="pill pill-muted" title={ex.title} onClick={() => void ask(ex.question)}>
            {ex.question}
          </button>
        ))}
      </div>
      {error ? <ErrorNote message={error} /> : null}
      {result ? (
        <>
          <p role="status">
            <StatusPill status={result.supported ? 'SUPPORTED' : 'NOT SUPPORTED'} tone={result.supported ? 'ok' : 'warn'} />{' '}
            {result.intentTitle ? <span className="muted">{result.intentTitle} · </span> : null}
            {result.answer}
          </p>
          {result.note ? <p className="muted small">{result.note}</p> : null}
          {result.truncated ? (
            <p className="muted small">
              Showing {result.rows.length} of {result.total}.
            </p>
          ) : null}
          {!result.supported ? (
            <>
              {result.closestIntents.length > 0 ? (
                <p className="small">Closest question types: {result.closestIntents.map((c) => c.title).join('; ')}</p>
              ) : null}
              {result.exampleQuestions.length > 0 ? (
                <ul>
                  {result.exampleQuestions.map((q) => (
                    <li key={q} className="small">
                      <button type="button" className="pill pill-muted" onClick={() => void ask(q)}>
                        {q}
                      </button>
                    </li>
                  ))}
                </ul>
              ) : null}
            </>
          ) : null}
          {result.rows.length > 0 ? (
            <DataTable<EvidenceQueryRow>
              rows={result.rows}
              rowKey={(r) => `${r.evidenceId ?? ''}|${r.application ?? ''}|${r.rcId ?? ''}|${r.environment ?? ''}`}
              columns={[
                {
                  header: 'Evidence ID',
                  cell: (r) => (r.evidenceId ? <Link to={`/evidence/${r.evidenceId}`}>{r.evidenceId.slice(0, 8)}</Link> : '—'),
                },
                { header: 'Version', cell: (r) => r.version ?? '—' },
                { header: 'Application', cell: (r) => r.application ?? '—' },
                { header: 'Environment', cell: (r) => r.environment ?? '—' },
                { header: 'RC', cell: (r) => (r.rcId ? `${r.rcId} ${r.rcName ?? ''}` : '—') },
                {
                  header: 'Framework(s)',
                  cell: (r) => (
                    <span title={r.mappingLabel ?? undefined}>
                      {r.frameworks.join(', ') || '—'}
                      {r.mappingLabel ? ' (demo mapping)' : ''}
                    </span>
                  ),
                },
                { header: 'Source', cell: (r) => r.source ?? '—' },
                { header: 'Collected', cell: (r) => when(r.collectedAt) },
                { header: 'SHA-256', cell: (r) => (r.sha256 ? <code title={r.sha256}>{r.sha256.slice(0, 12)}</code> : '—') },
                {
                  header: 'Implementation',
                  cell: (r) => (r.implementationStatus ? <StatusPill status={r.implementationStatus} /> : '—'),
                },
                { header: 'Auditor', cell: (r) => (r.auditorStatus ? <StatusPill status={r.auditorStatus} /> : '—') },
                {
                  header: 'Notes',
                  cell: (r) => (
                    <>
                      {r.mock ? (
                        <span className="pill pill-warn" title="mock=true, productionEvidence=false">
                          MOCK
                        </span>
                      ) : null}{' '}
                      {r.note ?? ''}
                    </>
                  ),
                },
              ]}
            />
          ) : null}
        </>
      ) : null}
    </Section>
  )
}
