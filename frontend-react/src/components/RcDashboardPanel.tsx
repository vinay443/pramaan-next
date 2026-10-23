import { useState } from 'react'
import { getRcDashboard, verifyEvidenceIntegrity } from '../api/endpoints'
import type { RcDashboardFilters, RcDashboardRow, RcFrameworkTag } from '../api/types'
import { useAsync } from '../hooks/useAsync'
import { DataTable, Loading, Section, StatusPill, WidgetError } from './ui'

const STATUS_TONE: Record<string, 'ok' | 'bad' | 'warn' | 'muted'> = {
  IMPLEMENTED: 'ok',
  NOT_IMPLEMENTED: 'bad',
  INSUFFICIENT_EVIDENCE: 'warn',
  UNABLE_TO_DETERMINE: 'muted',
}

function fmt(iso?: string | null) {
  return iso ? new Date(iso).toLocaleString() : '—'
}

/** One framework chip; the title spells out that a demo mapping is unassessed and not authoritative. */
function FrameworkChip({ f }: { f: RcFrameworkTag }) {
  const title =
    `${f.code}: mapping ${f.mappingStrength}, ${f.authoritative ? 'authoritative' : 'not authoritative'}, ` +
    `source ${f.mappingSource}, ${f.validationStatus}`
  return (
    <span className="pill pill-muted" title={title} style={{ marginRight: 4 }}>
      {f.code}
      {f.mappingSource === 'DEMO' ? ' (demo)' : ''}
    </span>
  )
}

/**
 * Reusable-control rows of the Evidence Dashboard: persisted evidence + persisted system assessments only. The
 * implementation status is the system assessment; the auditor status is the evidence lifecycle state and is
 * never set by the assessment. Everything shown is DEMO / MOCK data and says so.
 */
export function RcDashboardPanel() {
  const [filters, setFilters] = useState<RcDashboardFilters>({})
  const data = useAsync(() => getRcDashboard(filters), [filters.application, filters.framework, filters.rcId, filters.status])
  const set = (patch: RcDashboardFilters) => setFilters((f) => ({ ...f, ...patch }))
  const [verifying, setVerifying] = useState<string>()
  const [verifyError, setVerifyError] = useState<string>()

  /** Recompute the stored content hash for this row's evidence and persist the result; never edits content or hash. */
  async function verify(evidenceId: string) {
    setVerifying(evidenceId)
    setVerifyError(undefined)
    try {
      await verifyEvidenceIntegrity(evidenceId)
      data.reload()
    } catch (e) {
      setVerifyError(e instanceof Error ? e.message : String(e))
    } finally {
      setVerifying(undefined)
    }
  }
  const d = data.data

  return (
    <Section title="Reusable controls — implementation status">
      <p className="muted" role="note">
        <strong>{d?.demoLabel ?? 'DEMO / MOCK – NOT PRODUCTION EVIDENCE'}</strong>
        {' · '}
        {d?.mappingLabel || 'DEMO mapping – UNASSESSED, not authoritative, pending internal validation'}
        {' · '}Implementation status is the system assessment; Auditor status is the evidence review state and is
        never set automatically.
      </p>
      <div className="filter-row">
        <label>
          <span>Application</span>
          <select aria-label="Application" value={filters.application ?? ''} onChange={(e) => set({ application: e.target.value || undefined })}>
            <option value="">All</option>
            {(d?.applications ?? []).map((a) => <option key={a} value={a}>{a}</option>)}
          </select>
        </label>
        <label>
          <span>Framework</span>
          <select aria-label="Framework" value={filters.framework ?? ''} onChange={(e) => set({ framework: e.target.value || undefined })}>
            <option value="">All</option>
            {(d?.frameworks ?? []).map((f) => <option key={f} value={f}>{f}</option>)}
          </select>
        </label>
        <label>
          <span>Reusable control</span>
          <select aria-label="Reusable control" value={filters.rcId ?? ''} onChange={(e) => set({ rcId: e.target.value || undefined })}>
            <option value="">All</option>
            {(d?.reusableControls ?? []).map((r) => <option key={r} value={r}>{r}</option>)}
          </select>
        </label>
        <label>
          <span>Implementation status</span>
          <select aria-label="Implementation status" value={filters.status ?? ''} onChange={(e) => set({ status: e.target.value || undefined })}>
            <option value="">All</option>
            {(d?.statuses ?? []).map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
        </label>
      </div>
      {data.loading && !d ? <Loading what="reusable controls" /> : null}
      {data.error ? <WidgetError message={data.error} onRetry={data.reload} /> : null}
      {verifyError ? <p role="alert">{verifyError}</p> : null}
      {d ? (
        d.rows.length === 0 ? (
          <p className="muted">No reusable-control evidence yet. Start a demo run (POST /api/v1/demo-evidence/runs).</p>
        ) : (
          <DataTable<RcDashboardRow>
            rows={d.rows}
            rowKey={(r) => `${r.applicationSlug}|${r.environment ?? ""}|${r.rcId}|${r.evidenceId ?? ""}`}
            columns={[
              { header: 'Evidence ID', cell: (r) => <code title={r.sha256 ?? undefined}>{r.evidenceId ?? '—'}</code> },
              { header: 'Source', cell: (r) => r.source ?? '—' },
              { header: 'Application', cell: (r) => r.applicationSlug },
              { header: 'Environment', cell: (r) => r.environment ?? '—' },
              { header: 'Framework(s)', cell: (r) => r.frameworks.map((f) => <FrameworkChip key={f.code} f={f} />) },
              { header: 'RC ID', cell: (r) => r.rcId },
              { header: 'Reusable Control', cell: (r) => r.reusableControl ?? '—' },
              {
                header: 'Evidence',
                cell: (r) => (
                  <>
                    {r.evidenceName ?? '—'} <span className="pill pill-warn" title="mock=true, productionEvidence=false">MOCK</span>
                  </>
                ),
              },
              { header: 'Expected Result', cell: (r) => r.expectedResult },
              { header: 'Actual Result', cell: (r) => r.actualResult ?? '—' },
              {
                header: 'Implementation Status',
                cell: (r) => <StatusPill status={r.implementationStatus} tone={STATUS_TONE[r.implementationStatus]} />,
              },
              { header: 'Assessment Reason', cell: (r) => r.assessmentReason },
              { header: 'Auditor Status', cell: (r) => <StatusPill status={r.auditorStatus} /> },
              { header: 'Collection Time', cell: (r) => fmt(r.collectionTime) },
              {
                header: 'Metadata',
                cell: (r) =>
                  r.metadataComplete ? (
                    <StatusPill status="COMPLETE" tone="ok" />
                  ) : (
                    <span title={(r.missingMetadata ?? []).join(', ')}>
                      <StatusPill status={`MISSING: ${(r.missingMetadata ?? []).join(', ') || '—'}`} tone="warn" />
                    </span>
                  ),
              },
              {
                header: 'Integrity',
                cell: (r) => {
                  const state = r.integrityState ?? 'NOT_VERIFIED'
                  const tone = state === 'VERIFIED' ? 'ok' : state === 'MISMATCH' ? 'bad' : 'warn'
                  return (
                    <span title={r.integrityCheckedAt ? `last checked ${fmt(r.integrityCheckedAt)}` : 'never checked'}>
                      <StatusPill status={state} tone={tone} />{r.integrityFlagged ? ' ⚑' : ''}
                    </span>
                  )
                },
              },
              {
                header: '',
                cell: (r) =>
                  r.evidenceId ? (
                    <button disabled={verifying === r.evidenceId} onClick={() => void verify(r.evidenceId as string)}>
                      Verify
                    </button>
                  ) : null,
              },
            ]}
          />
        )
      ) : null}
    </Section>
  )
}
