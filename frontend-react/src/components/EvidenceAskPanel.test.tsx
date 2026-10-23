import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { EvidenceAskPanel } from './EvidenceAskPanel'

afterEach(() => vi.unstubAllGlobals())

const json = (body: unknown) =>
  new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })

const supported = {
  question: 'Which Mobile Banking controls are not implemented?',
  supported: true,
  intent: 'CONTROLS_BY_STATUS',
  intentTitle: 'Controls by implementation status',
  slots: {},
  answer: '1 control(s) with implementation status NOT_IMPLEMENTED (application mobile-banking). Implementation status: NOT_IMPLEMENTED 1.',
  total: 1,
  truncated: false,
  rows: [
    {
      evidenceId: '11111111-2222-3333-4444-555555555555',
      version: 1,
      application: 'mobile-banking',
      environment: 'DEMO',
      rcId: 'RC-001',
      rcName: 'Secure Configuration / Hardening',
      frameworks: ['C-SITE', 'ITPP'],
      source: 'RC_DEMO_MOCK',
      collectedAt: '2026-10-22T10:00:00Z',
      sha256: 'a'.repeat(64),
      implementationStatus: 'NOT_IMPLEMENTED',
      auditorStatus: 'DRAFT',
      integrityState: 'NOT_VERIFIED',
      mock: true,
      productionEvidence: false,
      mappingLabel: 'DEMO mapping – UNASSESSED',
      note: null,
    },
  ],
  unknownNames: [],
  closestIntents: [],
  exampleQuestions: [],
  note: 'Includes DEMO / MOCK – NOT PRODUCTION EVIDENCE.',
  readOnly: true,
  demoLabel: 'DEMO / MOCK – NOT PRODUCTION EVIDENCE',
}

const unsupported = {
  question: 'Delete all evidence',
  supported: false,
  intent: null,
  slots: {},
  answer: 'This assistant only reads governed ECS data; it cannot change, delete or run anything. Try one of the example questions.',
  total: 0,
  truncated: false,
  rows: [],
  unknownNames: [],
  closestIntents: [{ intent: 'EVIDENCE_BY_APP_FRAMEWORK', title: 'Evidence for an application and framework', missingSlots: [], examples: [] }],
  exampleQuestions: ['Show NetBanking DPSC evidence'],
  note: '',
  readOnly: true,
  demoLabel: 'DEMO / MOCK – NOT PRODUCTION EVIDENCE',
}

function stubApi(answer: unknown) {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      Promise.resolve(
        String(url).includes('/examples')
          ? json([{ intent: 'CONTROLS_BY_STATUS', title: 'Controls by implementation status', question: supported.question }])
          : json(answer),
      ),
    ),
  )
}

describe('EvidenceAskPanel', () => {
  it('shows example chips, the answer and a traceable results table with mock and demo-mapping labels', async () => {
    stubApi(supported)
    render(
      <MemoryRouter>
        <EvidenceAskPanel />
      </MemoryRouter>,
    )
    await userEvent.click(await screen.findByRole('button', { name: supported.question }))

    await waitFor(() => expect(screen.getByText(/1 control\(s\) with implementation status NOT_IMPLEMENTED/)).toBeInTheDocument())
    expect(screen.getByText('SUPPORTED')).toBeInTheDocument()
    expect(screen.getByText('RC-001 Secure Configuration / Hardening')).toBeInTheDocument()
    expect(screen.getByText(/C-SITE, ITPP \(demo mapping\)/)).toBeInTheDocument()
    expect(screen.getByText('MOCK')).toBeInTheDocument()
    expect(screen.getByText('aaaaaaaaaaaa')).toBeInTheDocument()
    expect(screen.getByText('11111111')).toBeInTheDocument()
  })

  it('shows an unsupported question as not supported with example questions and nothing in the table', async () => {
    stubApi(unsupported)
    render(
      <MemoryRouter>
        <EvidenceAskPanel />
      </MemoryRouter>,
    )
    await userEvent.type(screen.getByLabelText('Governed question'), 'Delete all evidence')
    await userEvent.click(screen.getByRole('button', { name: 'Ask governed question' }))

    await waitFor(() => expect(screen.getByText('NOT SUPPORTED')).toBeInTheDocument())
    expect(screen.getByText(/only reads governed ECS data/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Show NetBanking DPSC evidence' })).toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('does not enable Ask for an empty question', () => {
    stubApi(supported)
    render(
      <MemoryRouter>
        <EvidenceAskPanel />
      </MemoryRouter>,
    )
    expect(screen.getByRole('button', { name: 'Ask governed question' })).toBeDisabled()
  })
})
