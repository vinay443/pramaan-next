import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { EvidenceDetail } from '../pages/EvidenceDetail'
import { Layout } from './Layout'
import { setPersonaCode, clearPersona } from '../pages/PersonaLogin'

afterEach(() => {
  vi.unstubAllGlobals()
  clearPersona()
})

const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })

const evidence = {
  evidenceId: 'e-1', evidenceKey: 'k', applicationSlug: 'payments', controlId: 'PAY-ORA-01', framework: 'PREDEFINED',
  sourceSystem: 'PREDEFINED_QUERY', currentVersion: 1, lifecycleState: 'SUBMITTED', createdAt: '2026-12-30T10:00:00Z',
  updatedAt: '2026-12-30T10:00:00Z', tags: {}, integrityStatus: 'PASS',
  latest: { version: 1, sha256: 'a', metadata: { collectionStatus: 'SUCCESS' }, collectedAt: '2026-12-30T10:00:00Z' },
}

function open() {
  return render(
    <MemoryRouter initialEntries={['/evidence/e-1']}>
      <Routes>
        <Route path="login" element={<p>login page</p>} />
        <Route element={<Layout />}>
          <Route path="evidence/:id" element={<EvidenceDetail />} />
        </Route>
      </Routes>
    </MemoryRouter>,
  )
}

describe('Phase 1 evidence detail', () => {
  it('shows the observed value and Awaiting Review, and sends the App Owner role for observations', async () => {
    setPersonaCode('APP')
    const fetch = vi.fn(async (url: string, _init?: RequestInit) => {
      if (url.includes('/content')) return json({ value: 'NO', output: 'ENCRYPTED=NO' })
      if (url.endsWith('/evidence/e-1')) return json(evidence)
      return new Response('{}', { status: 404 })
    })
    vi.stubGlobal('fetch', fetch)
    open()

    expect(await screen.findByText('ENCRYPTED=NO')).toBeInTheDocument()
    expect(screen.getByText('Awaiting Review')).toBeInTheDocument()
    const call = fetch.mock.calls.find(([url]) => url.endsWith('/observations'))
    expect(call?.[1]?.headers).toMatchObject({ 'X-Pramaan-Role': 'APP' })
  })

  it('sends a tab with no persona to login instead of calling the backend', () => {
    const fetch = vi.fn()
    vi.stubGlobal('fetch', fetch)
    open()

    expect(screen.getByText('login page')).toBeInTheDocument()
    expect(fetch).not.toHaveBeenCalled()
  })
})
