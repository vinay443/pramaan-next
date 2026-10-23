import { useState } from 'react'
import { verifyAllEvidenceIntegrity } from '../api/endpoints'
import { ErrorNote, StatCard, StatusPill } from './ui'

const STATES = ['VERIFIED', 'MISMATCH', 'NOT_VERIFIED', 'CONTENT_UNAVAILABLE'] as const

/** Persisted integrity state counts (current version of every record) plus a bounded "Verify all" action. */
export function IntegrityStatesPanel({ states, onVerified }: { states?: Record<string, number>; onVerified: () => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  const [note, setNote] = useState<string>()

  async function verifyAll() {
    setBusy(true)
    setError(undefined)
    try {
      const r = await verifyAllEvidenceIntegrity()
      setNote(`Verified ${r.scanned} record(s)${r.truncated ? ` (first ${r.limit} only)` : ''}.`)
      onVerified()
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div>
      <div className="stat-grid">
        {STATES.map((s) => (
          <StatCard key={s} label={s.replace('_', ' ')} value={states?.[s] ?? 0} />
        ))}
      </div>
      <button disabled={busy} onClick={() => void verifyAll()}>
        Verify all
      </button>
      {note ? <span role="status"> {note}</span> : null}
      {error ? <ErrorNote message={error} /> : null}
    </div>
  )
}

/**
 * One-line integrity summary for the Dashboard. The recomputed hash check (intact / checked) runs on every load, but
 * a record only counts as VERIFIED once someone has run Verify, so until then the line says "not yet verified" instead
 * of a PASS that could be read as a verification.
 */
export function IntegritySummaryLine({
  integrity,
  states,
  tone,
}: {
  integrity: { checked: number; intact: number; mismatch: number; missingObject: number }
  states?: Record<string, number>
  tone: string
}) {
  const problems = integrity.mismatch > 0 || integrity.missingObject > 0
  const verified = states?.VERIFIED
  const notYetVerified = states !== undefined && !problems && (verified ?? 0) < integrity.checked
  if (notYetVerified) {
    return (
      <p>
        <StatusPill status="NOT VERIFIED" tone="warn" /> {integrity.checked} current versions, not yet verified (
        {verified ?? 0} verified so far). Click <strong>Verify all</strong> to record a verification.
      </p>
    )
  }
  return (
    <p>
      <StatusPill status={tone} /> {integrity.intact}/{integrity.checked} current versions verified intact
      {integrity.mismatch > 0 ? `, ${integrity.mismatch} mismatch` : ''}
      {integrity.missingObject > 0 ? `, ${integrity.missingObject} missing from store` : ''}.
    </p>
  )
}
