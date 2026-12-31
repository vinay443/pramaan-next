import { evidenceContentUrl } from '../api/endpoints'
import type { EvidenceView } from '../api/types'
import { useAsync } from '../hooks/useAsync'
import { QueryRunHistory } from './QueryRunHistory'
import { ErrorNote, Loading, Section } from './ui'

/** A Phase 1 control's evidence: what was observed, with no verdict until a person reviews it. */
export function isCollectedEvidence(ev: EvidenceView): boolean {
  return ev.sourceSystem === 'PREDEFINED_QUERY' && !!ev.latest?.metadata?.collectionStatus
}

export function CollectedResult({ evidence }: { evidence: EvidenceView }) {
  const content = useAsync(async () => {
    const res = await fetch(evidenceContentUrl(evidence.evidenceId))
    if (!res.ok) throw new Error(`Could not read the evidence content (HTTP ${res.status})`)
    return (await res.json()) as { value?: string; output?: string; command?: string; assetId?: string }
  }, [evidence.evidenceId, evidence.currentVersion])

  return (
    <Section title="Observed result">
      {content.loading ? <Loading what="observed value" /> : null}
      {content.error ? <ErrorNote message={content.error} /> : null}
      {content.data ? (
        <>
          <dl className="kv">
            <dt>Observed value</dt>
            <dd>
              <strong>{content.data.value}</strong>
            </dd>
            <dt>Asset</dt>
            <dd>{content.data.assetId}</dd>
            <dt>Command</dt>
            <dd>
              <code>{content.data.command}</code>
            </dd>
          </dl>
          <h3>Raw output</h3>
          <pre className="json">{content.data.output}</pre>
        </>
      ) : null}
      <h3>Runs</h3>
      <QueryRunHistory evidenceId={evidence.evidenceId} />
    </Section>
  )
}
