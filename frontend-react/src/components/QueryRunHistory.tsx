import { Link } from 'react-router-dom'
import { listPredefinedQueryRuns } from '../api/endpoints'
import { useAsync } from '../hooks/useAsync'
import { DataTable, Empty, ErrorNote, Loading, StatusPill } from './ui'

/** Predefined-query runs, newest first, failed and unchanged ones included. */
export function QueryRunHistory({ controlId, evidenceId }: { controlId?: string; evidenceId?: string }) {
  const runs = useAsync(() => listPredefinedQueryRuns({ controlId, evidenceId }), [controlId, evidenceId])

  if (runs.loading) return <Loading what="execution history" />
  if (runs.error) return <ErrorNote message={runs.error} />
  if (!runs.data?.length) return <Empty message="No runs recorded yet." />
  return (
    <DataTable
      rows={runs.data}
      rowKey={(r) => r.id}
      columns={[
        { header: 'Run at', cell: (r) => new Date(r.runAt).toLocaleString() },
        { header: 'Control', cell: (r) => <code>{r.controlId}</code> },
        { header: 'Application', cell: (r) => r.applicationSlug },
        { header: 'Mode', cell: (r) => <StatusPill status={r.mode} /> },
        { header: 'Outcome', cell: (r) => <StatusPill status={r.outcome} /> },
        { header: 'Reason', cell: (r) => r.error ?? '' },
        {
          header: 'Evidence',
          cell: (r) => (r.evidenceId ? <Link to={`/evidence/${r.evidenceId}`}>View</Link> : 'none'),
        },
      ]}
    />
  )
}
