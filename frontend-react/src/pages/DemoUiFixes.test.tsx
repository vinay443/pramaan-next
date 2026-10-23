import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { apiFetch } from '../api/client'
import { PERSONAS, PERSONA_STORAGE_KEY, PersonaLogin } from './PersonaLogin'
import { SourceTable } from './Scheduler'
import { EvidenceRepository } from './EvidenceRepository'
import { EvidenceAskPanel, DEMO_QUESTIONS } from '../components/EvidenceAskPanel'
import { IntegritySummaryLine } from '../components/IntegrityStatesPanel'
import { TechDriftPanel } from '../components/TechDriftPanel'
import { renderOffline } from '../test/render'
import type { RunView } from '../api/types'

afterEach(() => {
  vi.unstubAllGlobals()
  sessionStorage.removeItem(PERSONA_STORAGE_KEY)
})

const json = (body: unknown) =>
  new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })

describe('governed evidence questions send the persona headers', () => {
  it('POST /api/v1/evidence-query/ask and GET /examples carry X-Pramaan-Role and X-Pramaan-User', async () => {
    sessionStorage.setItem(PERSONA_STORAGE_KEY, 'ADMIN')
    const sent: Array<{ url: string; headers: Record<string, string> }> = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: { headers: Record<string, string> }) => {
        sent.push({ url: String(url), headers: init.headers })
        return { ok: true, status: 200, statusText: 'OK', text: async () => '{}' }
      }),
    )
    await apiFetch('/api/v1/evidence-query/ask', { method: 'POST', body: { question: 'x' } })
    await apiFetch('/api/v1/evidence-query/examples')
    expect(sent).toHaveLength(2)
    for (const s of sent) {
      expect(s.headers).toMatchObject({ 'X-Pramaan-Role': 'ADMIN', 'X-Pramaan-User': 'Admin' })
    }
  })
})

describe('governed question chips', () => {
  it('still offer the runbook questions when the examples list cannot be loaded', async () => {
    renderOffline(<EvidenceAskPanel />)
    for (const q of DEMO_QUESTIONS) {
      expect(await screen.findByRole('button', { name: q })).toBeInTheDocument()
    }
    expect(DEMO_QUESTIONS).toContain('Which Mobile Banking controls are not implemented?')
  })
})

describe('hash integrity summary', () => {
  const integrity = { checked: 5, intact: 5, mismatch: 0, missingObject: 0 }

  it('says "not yet verified" (no PASS) while nothing has been verified', () => {
    render(
      <IntegritySummaryLine
        integrity={integrity}
        states={{ VERIFIED: 0, NOT_VERIFIED: 5, MISMATCH: 0, CONTENT_UNAVAILABLE: 0 }}
        tone="PASS"
      />,
    )
    expect(screen.getByText(/5 current versions, not yet verified/)).toBeInTheDocument()
    expect(screen.queryByText('PASS')).not.toBeInTheDocument()
    expect(screen.queryByText(/verified intact/)).not.toBeInTheDocument()
  })

  it('reports PASS and "verified intact" once every current version has been verified', () => {
    render(
      <IntegritySummaryLine
        integrity={integrity}
        states={{ VERIFIED: 5, NOT_VERIFIED: 0, MISMATCH: 0, CONTENT_UNAVAILABLE: 0 }}
        tone="PASS"
      />,
    )
    expect(screen.getByText('PASS')).toBeInTheDocument()
    expect(screen.getByText(/5\/5 current versions verified intact/)).toBeInTheDocument()
  })

  it('keeps FAIL and the mismatch count when a hash does not match', () => {
    render(
      <IntegritySummaryLine integrity={{ ...integrity, intact: 4, mismatch: 1 }} states={{ VERIFIED: 0, NOT_VERIFIED: 5 }} tone="FAIL" />,
    )
    expect(screen.getByText('FAIL')).toBeInTheDocument()
    expect(screen.getByText(/1 mismatch/)).toBeInTheDocument()
  })
})

describe('Scheduler per-source table', () => {
  it('shows the rejected count and the rejected file with its reason', () => {
    const run = {
      perSource: {
        SHAREPOINT:
          'received=4 ingested=3 duplicates=1 failed=0 connectivity=CONNECTED rejected=1 rejectedDetail=[random-notes.txt: file name does not match the DRAFT naming convention (unconfirmed) {Application}_{Env}_{RC-ID}_{YYYYMMDD}_{description}.{ext}]',
        MOCK_JIRA: 'received=2 ingested=2 duplicates=0 failed=0 connectivity=CONNECTED',
      },
    } as unknown as RunView
    render(<SourceTable run={run} />)
    expect(screen.getByRole('columnheader', { name: 'Rejected' })).toBeInTheDocument()
    expect(screen.getByRole('columnheader', { name: 'Rejected files' })).toBeInTheDocument()
    const sp = screen.getByText('SHAREPOINT').closest('tr') as HTMLElement
    expect(within(sp).getByText(/random-notes\.txt: file name does not match the DRAFT naming convention/)).toBeInTheDocument()
    const jira = screen.getByText('MOCK_JIRA').closest('tr') as HTMLElement
    expect(within(jira).queryByText(/random-notes/)).not.toBeInTheDocument()
  })
})

describe('login persona options', () => {
  it('gives every option, CIO included, an explicit value', () => {
    render(
      <MemoryRouter>
        <PersonaLogin />
      </MemoryRouter>,
    )
    const options = [...(screen.getByLabelText('Login') as HTMLSelectElement).options].filter((o) => o.value !== '')
    expect(options.map((o) => o.getAttribute('value'))).toEqual(PERSONAS.map((p) => p.code))
    expect(screen.getByRole('option', { name: 'CIO' })).toHaveAttribute('value', 'CIO')
  })
})

describe('Repository rows link to the evidence detail page', () => {
  it('has a link per row to /evidence/<id> and says the integrity badge is checked on load', async () => {
    renderOffline(<EvidenceRepository />)
    expect(await screen.findByText('Results — 6')).toBeInTheDocument()
    const links = screen.getAllByRole('link').filter((a) => /^\/evidence\/[^/]+$/.test(a.getAttribute('href') ?? ''))
    expect(links.length).toBeGreaterThanOrEqual(6)
    expect(screen.getByRole('columnheader', { name: /Integrity \(checked on load\)/ })).toBeInTheDocument()
  })
})

describe('Technology baseline and drift panel', () => {
  const baseline = (version: number) => ({
    id: `b${version}`,
    applicationSlug: 'payments',
    environment: 'PROD',
    version,
    components: [{ name: 'PostgreSQL', version: version === 1 ? 'DEMO-1.0' : 'DEMO-2.0', role: 'DATABASE' }],
    platform: {},
    source: 'x',
    reason: 'APPLY',
    capturedAt: '2026-10-22T10:00:00Z',
    mock: true,
    demoLabel: 'DEMO',
  })
  const event = (status: string, plan?: Record<string, unknown>) => ({
    id: 'e1',
    applicationSlug: 'payments',
    environment: 'PROD',
    baselineVersion: 1,
    status,
    recommendation: 'PARTIAL',
    diffHash: 'h',
    source: 'TECH_PROFILE_MOCK',
    items: [{ type: 'VERSION_CHANGED', technology: 'PostgreSQL', from: 'DEMO-1.0', to: 'DEMO-2.0' }],
    impact: {
      affectedRcs: [{ rcId: 'RC-003', reason: 'r' }],
      coverage: [{ technology: 'PostgreSQL', coverage: 'REUSE', evidence: 'pq' }],
      recommendation: 'PARTIAL',
      itemPolicy: {},
      revalidation: [],
    },
    plan: plan ?? null,
    createdAt: '2026-10-22T10:00:00Z',
    updatedAt: '2026-10-22T10:00:00Z',
    mock: true,
    demoLabel: 'DEMO',
  })

  it('shows the new baseline version on the event card and clears the old check message after Complete', async () => {
    let state: 'planned' | 'completed' = 'planned'
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string) => {
        const u = String(url)
        if (u.includes('/drift/check')) {
          return json({ checked: 3, eventsCreated: 2, alreadyOpen: 0, noDrift: 1, skipped: 0, results: [], mock: true, demoLabel: 'DEMO' })
        }
        if (u.endsWith('/reonboarding/complete')) {
          state = 'completed'
          return json(event('REONBOARDING_COMPLETED', { newBaselineVersion: 2 }))
        }
        if (u.includes('/drift/events')) {
          return json([state === 'planned' ? event('REONBOARDING_PLANNED', { mode: 'PARTIAL' }) : event('REONBOARDING_COMPLETED', { newBaselineVersion: 2 })])
        }
        if (u.includes('/baselines')) return json([state === 'planned' ? baseline(1) : baseline(2)])
        return json({})
      }),
    )
    render(<TechDriftPanel />)

    await userEvent.click(await screen.findByRole('button', { name: 'Run drift check' }))
    expect(await screen.findByText(/Checked 3: 2 new drift event\(s\)/)).toBeInTheDocument()
    expect(screen.getByText(/baseline v1/)).toBeInTheDocument()
    expect(screen.getByText(/Environment is the one in the application's onboarding profile/)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Complete re-onboarding' }))
    await waitFor(() => expect(screen.queryByText(/Checked 3:/)).not.toBeInTheDocument())
    await waitFor(() => expect(screen.getByText(/baseline v1 → v2/)).toBeInTheDocument())
    expect(screen.getByText('v2')).toBeInTheDocument()
  })
})
