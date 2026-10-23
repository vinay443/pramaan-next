import { useState } from 'react'
import { actOnDriftEvent, listDriftEvents, listTechBaselines, runDriftCheck } from '../api/endpoints'
import type { DriftAction } from '../api/endpoints'
import type { DriftEventView } from '../api/types'
import { useAsync } from '../hooks/useAsync'
import { DataTable, ErrorNote, Loading, Section, StatusPill, WidgetError } from './ui'

const OPEN = new Set(['DETECTED', 'IMPACT_ASSESSED', 'REONBOARDING_PLANNED'])

/**
 * Application technology baseline + drift on the Onboarding page: the baseline version per application, any drift
 * between it and the observed profile, the deterministic impact (affected RCs, collector coverage, PARTIAL / FULL
 * recommendation) and the plan / complete / dismiss actions. Re-onboarding is only ever started by a person here.
 * The observed profile is a DEMO / MOCK source.
 */
export function TechDriftPanel() {
  const baselines = useAsync(() => listTechBaselines(), [])
  const events = useAsync(() => listDriftEvents(), [])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  const [note, setNote] = useState<string>()

  async function check() {
    setBusy(true)
    setError(undefined)
    try {
      const r = await runDriftCheck()
      setNote(`Checked ${r.checked}: ${r.eventsCreated} new drift event(s), ${r.alreadyOpen} already open, ${r.noDrift} without drift.`)
      baselines.reload()
      events.reload()
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusy(false)
    }
  }

  async function act(id: string, action: DriftAction) {
    setBusy(true)
    setError(undefined)
    try {
      await actOnDriftEvent(id, action)
      setNote(undefined) // the earlier "Checked N …" message no longer describes what is on screen
      events.reload()
      baselines.reload()
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusy(false)
    }
  }

  const eventByApp = new Map<string, DriftEventView>()
  for (const e of events.data ?? []) {
    const cur = eventByApp.get(e.applicationSlug)
    if (!cur || (OPEN.has(e.status) && !OPEN.has(cur.status))) eventByApp.set(e.applicationSlug, e)
  }
  const latest = new Map<string, number>()
  for (const b of baselines.data ?? []) {
    const k = `${b.applicationSlug}|${b.environment}`
    latest.set(k, Math.max(latest.get(k) ?? 0, b.version))
  }
  const latestRows = (baselines.data ?? []).filter((b) => latest.get(`${b.applicationSlug}|${b.environment}`) === b.version)

  return (
    <Section
      title="Technology baseline and drift"
      actions={
        <button className="primary" disabled={busy} onClick={() => void check()}>
          Run drift check
        </button>
      }
    >
      <p className="muted" role="note">
        <strong>DEMO / MOCK – NOT PRODUCTION DATA.</strong> The observed profile comes from a mock source (
        <code>TECH_PROFILE_MOCK</code>, future CMDB feed). A drift never re-onboards by itself; existing assessments
        are not edited, only listed for revalidation.
      </p>
      {error ? <ErrorNote message={error} /> : null}
      {note ? <p role="status">{note}</p> : null}
      {baselines.loading && !baselines.data ? <Loading what="baselines" /> : null}
      {baselines.error ? <WidgetError message={baselines.error} onRetry={baselines.reload} /> : null}
      {baselines.data ? (
        <DataTable
          rows={latestRows}
          rowKey={(b) => `${b.applicationSlug}|${b.environment}`}
          columns={[
            { header: 'Application', cell: (b) => b.applicationSlug },
            {
              header: 'Profile environment',
              cell: (b) => (
                <span title="The environment in the application's onboarding profile (PROD unless the onboarding form set another). The demo evidence itself is tagged DEMO.">
                  {b.environment}
                </span>
              ),
            },
            { header: 'Baseline', cell: (b) => `v${b.version}` },
            {
              header: 'Technologies',
              cell: (b) => b.components.map((c) => `${c.name} ${c.version}`).join(', ') || '—',
            },
            {
              header: 'Drift',
              cell: (b) => {
                const e = eventByApp.get(b.applicationSlug)
                return e ? <StatusPill status={e.status} /> : <StatusPill status="NO_DRIFT" tone="ok" />
              },
            },
          ]}
        />
      ) : null}
      <p className="muted small">
        Environment is the one in the application's onboarding profile (PROD unless the onboarding form set another); the
        demo evidence is tagged DEMO.
      </p>
      {(events.data ?? []).map((e) => (
        <div key={e.id} className="card" style={{ marginTop: 12 }}>
          <h3>
            {e.applicationSlug} · {e.environment} · baseline v{e.baselineVersion}
            {e.status === 'REONBOARDING_COMPLETED' && typeof e.plan?.newBaselineVersion === 'number'
              ? ` → v${e.plan.newBaselineVersion}`
              : ''}{' '}
            <StatusPill status={e.status} />{' '}
            {e.recommendation ? <StatusPill status={`${e.recommendation} re-onboarding`} tone={e.recommendation === 'FULL' ? 'bad' : 'warn'} /> : null}
          </h3>
          <DataTable
            rows={e.items}
            rowKey={(i) => `${i.type}|${i.technology}`}
            columns={[
              { header: 'Drift', cell: (i) => i.type },
              { header: 'Technology', cell: (i) => i.technology },
              { header: 'Baseline', cell: (i) => i.from ?? '—' },
              { header: 'Observed', cell: (i) => i.to ?? '—' },
              {
                header: 'Collection',
                cell: (i) => {
                  const c = e.impact?.coverage.find((x) => x.technology.toLowerCase() === i.technology.toLowerCase())
                  return c ? <span title={c.evidence}><StatusPill status={c.coverage} tone={c.coverage === 'REUSE' ? 'ok' : 'warn'} /></span> : '—'
                },
              },
            ]}
          />
          {e.impact ? (
            <p>
              Affected RCs: {e.impact.affectedRcs.map((r) => r.rcId).join(', ') || '—'} · Revalidate:{' '}
              {e.impact.revalidation.length} (application, environment, RC) item(s)
            </p>
          ) : null}
          {OPEN.has(e.status) ? (
            <div className="row">
              {e.status === 'IMPACT_ASSESSED' ? (
                <button disabled={busy} onClick={() => void act(e.id, 'plan')}>Plan re-onboarding</button>
              ) : null}
              {e.status === 'REONBOARDING_PLANNED' ? (
                <button className="primary" disabled={busy} onClick={() => void act(e.id, 'complete')}>
                  Complete re-onboarding
                </button>
              ) : null}
              <button disabled={busy} onClick={() => void act(e.id, 'dismiss')}>Dismiss</button>
            </div>
          ) : null}
        </div>
      ))}
    </Section>
  )
}
