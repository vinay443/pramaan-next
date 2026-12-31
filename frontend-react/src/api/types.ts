// Wire types mirroring contracts/openapi/pramaan-backend.yaml.
// Keep field names identical to the contract.

export type Criticality = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'

export interface ApplicationUpsert {
  slug: string
  name: string
  businessUnit?: string
  criticality?: Criticality
  owner?: string
  technology?: string[]
}

export interface ApplicationView extends ApplicationUpsert {
  autoCreated: boolean
  /** Onboarded (true) vs deboarded (false). */
  active: boolean
  createdAt: string
  updatedAt: string
}

// ---- Use Case 5 — ECS Admin (users, roles, applications) ----------------

export interface AdminRole {
  id: string
  description: string
}

export interface AdminUserUpsert {
  username: string
  displayName: string
  email?: string
  roles: string[]
  active?: boolean
}

export interface AdminUserView {
  username: string
  displayName: string
  email?: string | null
  roles: string[]
  active: boolean
  createdAt: string
  updatedAt: string
}

export type IngestOutcome = 'CREATED' | 'NEW_VERSION' | 'DUPLICATE'

export interface IngestRequest {
  applicationSlug: string
  controlId: string
  framework: string
  sourceSystem: string
  sourceObjectId?: string
  title?: string
  contentType?: string
  contentBase64?: string
  contentText?: string
  collectedAt?: string
  collectedBy?: string
  metadata?: Record<string, string>
  tags?: Record<string, string>
}

export interface IngestResult {
  evidenceId: string
  evidenceKey: string
  applicationSlug: string
  controlId: string
  framework: string
  sourceSystem: string
  outcome: IngestOutcome | string
  version: number
  sha256: string
  sizeBytes: number
  /** Echoes the request's source object id — for a bulk file upload, the uploaded filename —
   *  so a DUPLICATE (or any other) outcome can be mapped back to the specific file. */
  sourceObjectId?: string | null
}

export interface BulkError {
  index: number
  message: string
}

/** One file of a UC02 bulk-upload batch. status: CREATED | NEW_VERSION | DUPLICATE | REJECTED | FAILED. */
export interface BulkFileOutcome {
  index: number
  filename: string
  archive?: string | null
  status: string
  code?: string | null
  message?: string | null
  evidenceId?: string | null
  version?: number | null
  sha256?: string | null
  sizeBytes?: number | null
  /** FAILED (storage / processing) files can be re-submitted; REJECTED ones must be fixed first. */
  retryable?: boolean
}

export interface BulkIngestResponse {
  received: number
  created: number
  newVersions: number
  duplicates: number
  failed: number
  results: IngestResult[]
  errors: BulkError[]
  /** Present on /bulk/upload: the batch (a BULK scheduler run) and its per-file outcomes. */
  batchId?: string
  status?: string
  uploadedBy?: string
  files?: BulkFileOutcome[]
}

export interface EvidenceVersionView {
  version: number
  sha256: string
  contentType: string
  sizeBytes: number
  objectKey: string
  collectedAt: string
  collectedBy?: string
  ingestionRunId?: string | null
  metadata: Record<string, string>
}

export type EvidenceLifecycleState =
  | 'DRAFT'
  | 'SUBMITTED'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXPIRED'
  | 'SUPERSEDED'
  | 'ARCHIVED'

export interface EvidenceView {
  evidenceId: string
  evidenceKey: string
  applicationSlug: string
  controlId: string
  framework: string
  sourceSystem: string
  sourceObjectId?: string | null
  title?: string | null
  currentVersion: number
  lifecycleState?: EvidenceLifecycleState | string
  createdAt: string
  updatedAt: string
  tags: Record<string, string>
  latest?: EvidenceVersionView | null
  integrityStatus?: IntegrityStatus
  /** Every required metadata field is present (computed from what is stored). */
  metadataComplete?: boolean
  missingMetadata?: string[]
  /** Persisted result of the last integrity verification of the current version. */
  integrityState?: IntegrityState
  integrityCheckedAt?: string | null
  integrityCheckedBy?: string | null
  integrityFlagged?: boolean
}

export type IntegrityState = "VERIFIED" | "MISMATCH" | "NOT_VERIFIED" | "CONTENT_UNAVAILABLE"

export interface IntegrityVerification {
  evidenceId: string
  version: number
  state: IntegrityState
  expectedSha256: string
  actualSha256?: string | null
  checkedAt: string
  checkedBy: string
  detail: string
  recordFlagged: boolean
}

export interface IntegrityVerifyAll {
  scanned: number
  byState: Record<string, number>
  truncated: boolean
  limit: number
  checkedAt: string
  checkedBy: string
}

/** UC04 hash-integrity verdict for a record's current version (SHA-256 recomputed from the object store). */
export type IntegrityStatus = 'VERIFIED' | 'TAMPERED' | 'UNKNOWN'

export type LifecycleAction = 'SUBMIT' | 'APPROVE' | 'REJECT' | 'RETIRE' | 'RESET'

export interface LifecycleEventView {
  fromState?: string | null
  toState: string
  action: string
  actor?: string | null
  note?: string | null
  occurredAt: string
}

export interface EvidenceLifecycleView {
  evidenceId: string
  applicationSlug: string
  controlId: string
  state: string
  effectiveState: string
  expired: boolean
  reviewedBy?: string | null
  reviewedAt?: string | null
  note?: string | null
  retentionDays: number
  ageDays?: number | null
  expiresAt?: string | null
  currentVersion: number
  history: LifecycleEventView[]
  /** Set only while the state is ARCHIVED (retention). */
  archivedAt?: string | null
}

// ---- outbound GRC sync (evidence + control-status summary) --------------

export type GrcSyncOutcome = 'SUCCESS' | 'FAILED'

export interface GrcSyncStatus {
  everSynced: boolean
  lastSyncedAt?: string | null
  lastOutcome?: GrcSyncOutcome | string | null
  externalReference?: string | null
  mock: boolean
  endpoint: string
  evidenceRecords: number
  controlsEvaluated: number
  compliancePct: number
  detail: string
}

export interface OnboardingPlanItem {
  slug: string
  name: string
  criticality: string
  frameworks: string[]
  sources: string[]
  unknownSources: string[]
  status: 'NEW' | 'EXISTS'
}

export interface OnboardingPlan {
  total: number
  toCreate: number
  existing: number
  items: OnboardingPlanItem[]
}

export interface OnboardingResult {
  applied: number
  created: number
  updated: number
  slugs: string[]
  collectionRunId?: string | null
}

// ---- Staged onboarding scan (rich intake form -> 5-phase async scan) ------
// Mirrors backend-java com.pramaan.backend.onboarding.OnboardingScanDtos.

export type OnboardingPhaseKey =
  | 'REGISTER_APPLICATION'
  | 'RESOLVE_FRAMEWORKS_CONTROLS'
  | 'VALIDATE_EVIDENCE_SOURCES'
  | 'TRIGGER_BASELINE_COLLECTION'
  | 'COMPUTE_INITIAL_POSTURE'

export type OnboardingScanStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface OnboardingScanRequest {
  slug: string
  name: string
  businessUnit?: string
  criticality?: Criticality
  owner?: string
  technology?: string[]
  dbTechnology?: string[]
  middlewareTechnology?: string[]
  osTechnology?: string[]
  frameworks?: string[]
  sources?: string[]
  customerFacing?: boolean
  internetFacing?: boolean
  environment?: string
  hostingCloud?: string
  dataClassification?: string
  authType?: string
  drRequired?: boolean
  backupRequired?: boolean
  objectStorageLocation?: string
  cmdbIdentifier?: string
  requestedBy?: string
}

export interface OnboardingScanPhase {
  phase: OnboardingPhaseKey | string
  status: OnboardingScanStatus | string
  message?: string | null
}

export interface OnboardingScanView {
  scanId: string
  applicationSlug: string
  status: OnboardingScanStatus | string
  currentPhase?: string | null
  phases: OnboardingScanPhase[]
  schedulerRunId?: string | null
  completenessPct?: number | null
  compliancePct?: number | null
  message?: string | null
  createdAt: string
  startedAt?: string | null
  finishedAt?: string | null
}

// ---- UC14 cross-application comparison --------------------------------

export interface ComparisonReport {
  generatedAt: string
  framework?: string | null
  applications: string[]
  frameworks: Array<{
    framework: string
    compliancePctByApp: Record<string, number>
    minPct: number
    maxPct: number
    spreadPct: number
  }>
  controls: Array<{
    framework: string
    controlId: string
    statusByApp: Record<string, string>
    consistent: boolean
  }>
  gaps: Array<{ applicationSlug: string; framework: string; controlId: string; status: string }>
}

// ---- UC16 enterprise + UC20 national dashboards ----------------------

export interface GroupPosture {
  key: string
  applications: number
  expected: number
  compliant: number
  compliancePct: number
  completenessPct: number
}

export interface EnterpriseDashboard {
  generatedAt: string
  portfolio: LeadershipDashboard
  byBusinessUnit: GroupPosture[]
  byCriticality: GroupPosture[]
  topRisks: AppPosture[]
}

export interface RegionPosture {
  region: string
  applications: string[]
  expected: number
  compliant: number
  compliancePct: number
  completenessPct: number
  rag: 'GREEN' | 'AMBER' | 'RED'
}

export interface NationalDashboard {
  generatedAt: string
  nationalCompliancePct: number
  nationalCompletenessPct: number
  applications: number
  regions: RegionPosture[]
}

// ---- national rollup (region x framework breakdown + lagging-region ranking) ----

export interface RegionFrameworkRow {
  region: string
  framework: string
  expected: number
  compliant: number
  compliancePct: number
}

/** gapVsNationalPct is negative when the region trails the national average. */
export interface RegionGap {
  region: string
  compliancePct: number
  gapVsNationalPct: number
  rag: 'GREEN' | 'AMBER' | 'RED'
}

export interface NationalRollup {
  generatedAt: string
  nationalCompliancePct: number
  nationalCompletenessPct: number
  applications: number
  byRegionFramework: RegionFrameworkRow[]
  laggingRegions: RegionGap[]
  // merged in from the former /enterprise dashboard
  portfolio: LeadershipDashboard
  regions: RegionPosture[]
  byBusinessUnit: GroupPosture[]
  byCriticality: GroupPosture[]
  topRisks: AppPosture[]
}

// ---- UC18 AI-assisted audit preparation ------------------------------

export interface PrepFinding {
  category: string
  severity: 'HIGH' | 'MEDIUM' | 'LOW'
  applicationSlug: string
  framework: string
  controlId: string
  detail: string
  action: string
}

export interface AuditPrepReport {
  generatedAt: string
  scope: string
  readinessScore: number
  totalFindings: number
  bySeverity: Record<string, number>
  findings: PrepFinding[]
  narrative: string
  model: string
  simulated: boolean
}

// ---- UC19 compliance trend & closure --------------------------------

export interface TrendPoint {
  takenAt: string
  expected: number
  compliant: number
  compliancePct: number
  completenessPct: number
  approvedEvidence: number
  openFindings: number
  evidenceCount: number
  integrityChecked: number
  integrityIntact: number
}

export interface TrendReport {
  generatedAt: string
  current: TrendPoint
  points: TrendPoint[]
  closure: {
    approvals: number
    rejections: number
    resubmissions: number
    avgDaysToApprove?: number | null
    approvalsByWeek: Record<string, number>
    /** Month-over-month % change in rejection count; null with <2 months of data. */
    rejectionTrendPct?: number | null
  }
  collection: Array<{ at: string; ingested: number; duplicates: number; failed: number }>
}

// ---- App Owner dashboard — evidence lifecycle summary (counts/rejections/SLA/aging) ---

export interface LifecycleStateCounts {
  draft: number
  submitted: number
  approved: number
  rejected: number
  expired: number
  superseded: number
  /** Retention-archived evidence; the seven values sum to the total. */
  archived?: number
}

export interface RejectionAuditRow {
  evidenceId: string
  applicationSlug: string
  framework: string
  controlId: string
  reason?: string | null
  rejectedBy?: string | null
  rejectedAt: string
  /** "Draft" | "Submitted" | "Re-upload Requested" | "Closed" */
  workflowState: string
}

/** Computed metric — no direct backend source; see EvidenceLifecycleSummaryService. */
export interface AuditorSla {
  reviewedWithinTarget: number
  totalReviewed: number
  pct?: number | null
  targetDays: number
}

/** Computed metric — DRAFT/SUBMITTED evidence aging in the review queue. */
export interface PendingAging {
  count: number
  avgDaysInQueue?: number | null
}

export interface EvidenceLifecycleSummary {
  applicationSlug: string
  generatedAt: string
  counts: LifecycleStateCounts
  rejections: RejectionAuditRow[]
  auditorSla: AuditorSla
  pendingAging: PendingAging
}

// ---- upcoming audit schedule ----------------------------------------------

export interface AuditScheduleRow {
  id: string
  framework: string
  auditName: string
  scheduledDate: string
  applicationSlugs: string[]
  readyCount: number
  totalCount: number
  readinessThresholdPct: number
}

export interface AuditScheduleReport {
  generatedAt: string
  readinessThresholdPct: number
  audits: AuditScheduleRow[]
}

// ---- Predefined technical query catalogue --------------------------

export interface PredefinedQueryItem {
  controlId: string
  technology: string
  controlName: string
  command: string
  frameworks: string[]
  evidenceType: string
  executableNow: boolean
  runtimeStatus: string
  controlFamily: string
  /** LIVE = collected from a real target; SIMULATED = generated output. */
  mode: string
}

export interface PredefinedQueryCatalog {
  total: number
  technologies: string[]
  frameworks: string[]
  controlFamilies: string[]
  items: PredefinedQueryItem[]
}

export interface PredefinedQueryRunResult {
  controlId: string
  technology: string
  applicationSlug: string
  mode: string
  outcome: string
  evidenceId?: string | null
  sha256?: string | null
  error?: string | null
  outputPreview?: string | null
}

/** One row of execution history; failed runs have a reason and no evidence. */
export interface PredefinedQueryRun {
  id: string
  controlId: string
  applicationSlug: string
  mode: string
  outcome: string
  evidenceId?: string | null
  sha256?: string | null
  error?: string | null
  runAt: string
}

export interface PredefinedQueryRunSummary {
  received: number
  ingested: number
  duplicates: number
  failed: number
  applicationSlug: string
  mode: string
  message: string
  results: PredefinedQueryRunResult[]
}

// ---- UC17 regulatory reporting -------------------------------------

export interface ReportInfo {
  name: string
  title: string
  formats: string[]
  params: string[]
}

/** One evidence item in the "evidence-summary" report (from the same code path as the per-evidence summary). */
export interface EvidenceSummaryReportEvidence {
  evidenceId: string
  version: number
  headline: string
  verdict: SummaryVerdict
  collectedAt: string | null
  integrity: SummaryHealth['integrity']
  freshness: SummaryHealth['freshness']
}

export interface EvidenceSummaryReportControl {
  application: string
  framework: string
  controlId: string
  controlName: string
  description: string | null
  status: Coverage
  /** Worst-of over the control's evidence; null for MISSING controls. */
  verdict: SummaryVerdict | null
  evidenceCount: number
  latestCollectedAt: string | null
  evidence: EvidenceSummaryReportEvidence[]
}

/** Body of GET /api/v1/reports/evidence-summary ("Evidence summary — audit documentation"). */
export interface EvidenceSummaryReport {
  generatedAt: string
  scope: { applicationSlug: string | null; framework: string | null }
  totals: {
    controlsExpected: number
    controlsWithEvidence: number
    controlsMissing: number
    evidenceRecords: number
    byVerdict: Record<SummaryVerdict, number>
    stale: number
    integrityMismatch: number
  }
  truncated: boolean
  limits: string[]
  controls: EvidenceSummaryReportControl[]
}

export interface IntegrityReport {
  evidenceId: string
  version: number
  expectedSha256: string
  actualSha256?: string | null
  intact: boolean
  detail: string
}

// ---- UC17 regulator-ready filing (distinct from the generic reports) -------

export interface FrameworkFiling {
  framework: string
  regulator: string
  expected: number
  compliant: number
  nonCompliant: number
  missingEvidence: number
  compliancePct: number
}

export interface RegulatoryFiling {
  reportId: string
  title: string
  regulator: string
  scope: string
  framework: string
  periodStart: string
  periodEnd: string
  generatedAt: string
  preparedBy: string
  applicationsInScope: number
  controlsExpected: number
  controlsCompliant: number
  compliancePct: number
  evidenceRecords: number
  openGaps: number
  frameworks: FrameworkFiling[]
  attestation: string
}

export interface DeterministicQueryResult {
  name: string
  answerText: string
  generatedAt: string
  counts: Record<string, unknown>
  rows: Array<Record<string, unknown>>
}

// ---- Use Case 4 — consolidated evidence dashboard + hash integrity ------

export interface EvidenceDashboard {
  generatedAt: string
  records: number
  versions: number
  applications: number
  frameworks: number
  sources: number
  staleAfterDays: number
  freshness: { fresh: number; aging: number; stale: number; unknown: number }
  integrity: { checked: number; intact: number; mismatch: number; missingObject: number }
  duplicateHashes: number
  bySource: Array<Record<string, unknown>>
  /** Persisted integrity state of every record current version. */
  integrityStates?: Record<string, number>
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export type RunTrigger = 'MANUAL' | 'SCHEDULED' | 'BULK'
export type RunStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'FAILED'

export interface RunRequest {
  applications?: string[]
  frameworks?: string[]
  sources?: string[]
  requestedBy?: string
}

export interface RunView {
  runId: string
  trigger: RunTrigger | string
  status: RunStatus | string
  requestedBy?: string
  applications: string[]
  frameworks: string[]
  sources: string[]
  received: number
  ingested: number
  duplicates: number
  failed: number
  message?: string
  perSource: Record<string, string>
  sourceStatus?: Record<string, string>
  scheduleId?: string | null
  scheduleName?: string | null
  retryOfRunId?: string | null
  triggeredBy?: string | null
  scheduleFrequency?: string | null
  scheduleCreatedBy?: string | null
  durationMs?: number | null
  slaSeconds?: number
  queuedMs?: number | null
  slaStatus?: 'WITHIN_SLA' | 'BREACHED' | 'RUNNING' | string
  sourceResults?: Array<{ source: string; status: string; evidenceCount: number; errorCode?: string | null; errorMessage?: string | null }>
  sourceErrors?: Record<string, { errorCode: string; errorMessage?: string | null }>
  createdAt: string
  startedAt?: string | null
  finishedAt?: string | null
}

// GET /api/v1/agents (contract AgentDescriptorView) — also the shape of the
// `agent describe` output from agents-go. Served from mock data when offline.
export interface AgentCheckInfo {
  id: string
  controlId: string
  framework: string
  title: string
}
export interface AgentCollectorInfo {
  type: string
  technologies: string[]
  checks: AgentCheckInfo[]
}
export interface AgentDescriptor {
  agentId: string
  agentName: string
  host: string
  environment: string
  simulation: boolean
  generatedAt: string
  collectors: AgentCollectorInfo[]
  totalChecks: number
}

// contracts/openapi/pramaan-backend.yaml — CheckStatus / CheckDefView / CheckResultView.

export type CheckStatus = 'PASS' | 'WARNING' | 'FAIL' | 'NOT_APPLICABLE'

export interface CheckDefView {
  checkId: string
  collector: string
  technology: string
  controlId: string
  framework: string
  title: string
}

export interface CheckResultView {
  id: string
  evidenceId: string
  evidenceVersion: number
  applicationSlug: string
  checkId: string
  controlId: string
  framework: string
  sourceSystem: string
  status: CheckStatus | string
  observed: string
  expected: string
  detail: string
  collectedAt: string
}

export interface EvaluationSummary {
  evaluatedAt: string
  evidenceEvaluated: number
  resultsWritten: number
  byStatus: Record<string, number>
}

export interface CheckResultParams {
  applicationSlug?: string
  framework?: string
  controlId?: string
  sourceSystem?: string
  status?: string
  page?: number
  size?: number
}

export interface EvidenceQueryParams {
  applicationSlug?: string
  framework?: string
  controlId?: string
  sourceSystem?: string
  collectedAfter?: string
  collectedBefore?: string
  tag?: string
  technology?: string
  collectionMethod?: string
  page?: number
  size?: number
}

// ---- Phase 2 (insight) — contracts/openapi/pramaan-backend.yaml #/insight ----

export type Coverage = 'COVERED' | 'STALE' | 'MISSING'

export interface ControlCoverage {
  framework: string
  controlId: string
  title: string
  coverage: Coverage | string
  evidenceId?: string | null
  currentVersion?: number | null
  lastCollectedAt?: string | null
  ageDays?: number | null
}

export interface CompletenessReport {
  applicationSlug: string
  framework?: string | null
  generatedAt: string
  staleAfterDays: number
  expected: number
  covered: number
  stale: number
  missing: number
  completenessPct: number
  controls: ControlCoverage[]
}

// ---- per-evidence-item completeness (audit-readiness at the item level) ----

export interface EvidenceCompletenessFactor {
  factor: string
  status: 'ok' | 'fail' | string
  detail: string
}

export type CompletenessBand = 'COMPLETE' | 'PARTIAL' | 'INCOMPLETE'

export interface EvidenceCompletenessItem {
  evidenceId: string
  applicationSlug: string
  framework: string
  controlId: string
  sourceSystem: string
  collectedBy?: string | null
  technology?: string | null
  currentVersion: number
  lastCollectedAt?: string | null
  ageDays?: number | null
  sha256?: string | null
  integrityStatus?: IntegrityStatus
  completenessPct: number
  band: CompletenessBand | string
  factors: EvidenceCompletenessFactor[]
}

export interface EvidenceCompletenessReport {
  applicationSlug?: string | null
  framework?: string | null
  generatedAt: string
  staleAfterDays: number
  totalItems: number
  avgCompletenessPct: number
  completeCount: number
  partialCount: number
  incompleteCount: number
  items: EvidenceCompletenessItem[]
}

// ---- framework/control rollup (Evidence Completeness page, aggregated view) ----

export interface FrameworkCompletenessRow {
  framework: string
  totalControls: number
  controlsEvaluated: number
  controlsNotEvaluated: number
  /** Null when no control in this framework has any evidence yet. */
  avgCompletenessPct: number | null
}

export interface ControlCompletenessRow {
  controlId: string
  title: string
  evaluated: boolean
  /** Null (not 0%) when the control has no mapped evidence. */
  completenessPct: number | null
  evidenceCount: number
}

export interface SimilarEvidence {
  evidenceId: string
  applicationSlug: string
  framework: string
  controlId: string
  sha256?: string | null
  score: number
  crossApplication: boolean
  sameControl: boolean
  exactDuplicate: boolean
  reuseHint: string
}

export interface ReuseResult {
  queryEvidenceId?: string | null
  queryText?: string | null
  embeddingModel: string
  vectorStore: 'memory' | 'pgvector' | string
  indexed: number
  querySha256?: string | null
  exactDuplicates: SimilarEvidence[]
  matches: SimilarEvidence[]
}

/** Mock-only detail record behind a "Find similar evidence" result row (drives the detail modal). */
export interface ReuseEvidenceDetail {
  evidenceId: string
  applicationSlug: string
  framework: string
  controlId: string
  evidenceType: string
  technology: string
  sourceSystem: string
  /** Short human summary, also part of the demo similarity text. */
  title: string
  fileName: string
  contentType: string
  sizeBytes: number
  uploadedAt: string
  collectedBy: string
  version: number
  sha256: string
  /** Short mock content preview. */
  preview: string
}

// ---- reuse by control (cross-framework) ---------------------------

export interface ControlFrameworks {
  controlId: string
  frameworks: string[]
}

export interface ControlReuseEvidence {
  evidenceId: string
  applicationSlug: string
  controlId: string
  sourceSystem: string
  collectionMethod?: string | null
  collectedAt?: string | null
  sha256?: string | null
  mappedFrameworks: string[]
}

export interface ControlReuseResult {
  controlId: string
  frameworks: string[]
  evidence: ControlReuseEvidence[]
}

/** Worst-of over persisted check results; NOT_ASSESSED when none exist. */
export type SummaryVerdict = 'PASS' | 'WARNING' | 'FAIL' | 'NOT_APPLICABLE' | 'NOT_ASSESSED' | 'AWAITING_REVIEW'
export type SummaryContentKind =
  | 'CHECK_BUNDLE'
  | 'INTEGRATION_OBJECT'
  | 'QUERY_RESULT'
  | 'STRUCTURED_DATA'
  | 'TEXT'
  | 'DOCUMENT'
  | 'IMAGE'
  | 'BINARY'
  | 'UNAVAILABLE'

export interface SummaryAlsoSatisfies {
  framework: string
  controlId: string
  name: string
}

export interface SummaryControl {
  controlId: string
  name: string
  /** Verbatim ECS Control Library text; legacy controls fall back to their title; null when unknown. */
  description: string | null
  framework: string
  source: 'LEGACY' | 'LIBRARY' | 'UNKNOWN'
  alsoSatisfies: SummaryAlsoSatisfies[]
}

export interface SummaryCheck {
  checkId: string
  status: 'PASS' | 'WARNING' | 'FAIL' | 'NOT_APPLICABLE'
  observed?: string | null
  expected?: string | null
  detail?: string | null
}

/** pointer: JSON Pointer, "line N", "row N", "page N", or "record". */
export interface SummaryFact {
  label: string
  value: string
  pointer: string
}

export interface SummaryFinding {
  severity: 'INFO' | 'WARNING' | 'FAIL'
  message: string
  pointer: string
}

export interface SummaryHealth {
  integrity: 'INTACT' | 'MISMATCH' | 'UNVERIFIABLE'
  collectedAt?: string | null
  ageDays?: number | null
  freshness: 'CURRENT' | 'STALE'
  lifecycleState: string
  versionCount: number
  missingTags: string[]
}

/** Deterministic, rule-based summary of one evidence version (no AI model). See the OpenAPI EvidenceSummary schema. */
export interface EvidenceSummary {
  evidenceId: string
  applicationSlug: string
  framework: string
  controlId: string
  /** Always `deterministic-rules/v1`. */
  model: string
  /** True iff the evidence version's metadata says simulated=true. */
  simulated: boolean
  /** Always false — kept for backward compatibility. */
  modelGenerated: boolean
  summary: string
  groundedOn: string[]
  generatedAt: string
  method: 'DETERMINISTIC_RULES'
  version: number
  sha256: string
  contentKind: SummaryContentKind
  verdict: SummaryVerdict
  headline: string
  control: SummaryControl
  checks: SummaryCheck[]
  facts: SummaryFact[]
  findings: SummaryFinding[]
  health: SummaryHealth
  limits: string[]
}

export interface NlQueryResult {
  question: string
  interpretedAs: string
  matchedQuery: string
  answer: Record<string, unknown>
  narrative: string
  model: string
  simulated: boolean
  /** False when the narrative is a deterministic prompt digest, not model output. */
  modelGenerated: boolean
  /** False when the question matched no supported intent. */
  supported: boolean
  /** The question types the deterministic router can actually answer. */
  supportedQuestionTypes: string[]
  generatedAt: string
}

export type ControlStatus =
  | 'COMPLIANT'
  | 'PARTIALLY_COMPLIANT'
  | 'NON_COMPLIANT'
  | 'NOT_ASSESSED'
  | 'MISSING_EVIDENCE'

export interface ControlPosture {
  framework: string
  controlId: string
  status: ControlStatus | string
  detail: string
  /** Open audit observations on this control (UC01-FT014 follow-up). */
  openObservations?: number
}

export interface ObservationView {
  id: string
  evidenceId: string
  controlId: string
  framework: string
  application: string
  text: string
  status: 'OPEN' | 'CLOSED' | string
  raisedByRole: string
  raisedBy?: string | null
  createdAt: string
  closedAt?: string | null
}

export interface FrameworkPosture {
  framework: string
  expected: number
  compliant: number
  partiallyCompliant: number
  nonCompliant: number
  notAssessed: number
  missingEvidence: number
  compliancePct: number
}

export interface ComplianceReport {
  applicationSlug: string
  generatedAt: string
  expected: number
  compliant: number
  compliancePct: number
  byFramework: FrameworkPosture[]
  controls: ControlPosture[]
}

// ---- Use Case 11 — leadership compliance dashboard (portfolio rollup) ----

export interface AppPosture {
  applicationSlug: string
  name: string
  criticality: string
  expected: number
  compliant: number
  compliancePct: number
  covered: number
  missing: number
  completenessPct: number
  nonCompliant: number
  missingEvidence: number
}

export interface LeadershipDashboard {
  generatedAt: string
  applications: number
  expected: number
  compliant: number
  compliancePct: number
  covered: number
  stale: number
  missing: number
  completenessPct: number
  checkVerdicts: Record<string, number>
  byApplication: AppPosture[]
  byFramework: FrameworkPosture[]
}

// ---- scheduled collection jobs (UC01-FT001) — contract ScheduleView / ScheduleOptions
export type ScheduleFrequency = 'HOURLY' | 'DAILY' | 'WEEKLY' | 'MINUTELY'

export interface ScheduleView {
  id: string
  name: string
  sourceSystem: string
  application: string
  evidenceType: string
  frequency: ScheduleFrequency | string
  active: boolean
  createdBy?: string
  createdAt: string
  nextRunAt?: string | null
  lastRunAt?: string | null
  /** Optimistic-lock version; sent back so a stale toggle is rejected with 409. */
  version?: number | null
}

export interface CreateScheduleRequest {
  name: string
  sourceSystem: string
  application: string
  evidenceType: string
  frequency: string
  createdBy?: string
}

export interface ScheduleOptions {
  sources: string[]
  applications: string[]
  evidenceTypes: string[]
  frequencies: string[]
}

export interface SourceConnectionView {
  sourceSystem: string
  status: 'VALID' | 'INVALID' | 'DISABLED' | string
  updatedAt?: string | null
  updatedBy?: string | null
}

export interface SystemStatus {
  serverStartedAt: string
  now: string
  activeSchedules: number
  slaSeconds?: number
}

// ---- run notifications (UC01-FT011) — contract NotificationView / NotificationSettings
export interface NotificationView {
  id: string
  createdAt: string
  type: 'RUN_COMPLETED' | 'RUN_PARTIAL' | 'RUN_FAILED' | string
  severity: 'INFO' | 'WARNING' | 'ERROR' | string
  title: string
  message: string
  runId?: string | null
  scheduleName?: string | null
  recipientRole: string
  channel: 'IN_APP' | 'EMAIL_SIMULATED' | string
  readAt?: string | null
}

export interface NotificationList {
  items: NotificationView[]
  unreadCount: number
}

export interface NotificationSettings {
  enabled: boolean
  notifyOnSuccess: boolean
  notifyOnFailure: boolean
  recipientRoles: string[]
  emailSimulated: boolean
  version?: number | null
}

// ---- security events (UC01-FT012) — contract SecurityEventView
export interface SecurityEventView {
  id: string
  occurredAt: string
  eventType: 'ACCESS_DENIED' | 'UNKNOWN_ROLE' | 'INPUT_REJECTED' | 'INVALID_IDENTIFIER' | string
  outcome: 'BLOCKED' | string
  role?: string | null
  actor?: string | null
  method?: string | null
  path?: string | null
  detail?: string | null
  remoteAddr?: string | null
}

// ---- dashboard KPIs (UC01-FT016) — contract DashboardKpis; every value is computed from stored data
export interface DashboardFilterParams {
  application?: string
  framework?: string
  collectionMethod?: string
  /** yyyy-MM-dd */
  from?: string
  /** yyyy-MM-dd, inclusive */
  to?: string
}

export interface DashboardEvidenceKpis {
  total: number
  counts: LifecycleStateCounts
  closed: number
  closureRatePct: number | null
  rejected: number
  expiringSoon: number
  expired: number
  retentionDays: number
  avgReviewTimeDays: number | null
  auditorSla: AuditorSla | null
  pendingAging: PendingAging | null
}

export interface DashboardAutomatedKpis {
  totalRuns: number
  scheduledRuns: number
  manualRuns: number
  bulkRuns: number
  completed: number
  partial: number
  failed: number
  inProgress: number
  successRatePct: number | null
  evidenceIngested: number
  duplicatesSkipped: number
  lastRun: { runId: string; status: string; at: string; scheduleName?: string | null } | null
  activeSchedules: number
  nextDueAt: string | null
  runsWithinSla: number
  runsBreached: number
  slaSeconds: number
  openObservations: number
  unreadNotifications: number
}

export interface DashboardKpis {
  generatedAt: string
  filters: Record<string, string | null>
  evidence: DashboardEvidenceKpis
  automated: DashboardAutomatedKpis
}

// ---- retention policy & archival (UC01-FT017) — contract RetentionPolicy / ArchiveResult / RetentionRun
export interface RetentionPolicy {
  retentionDays: number
  updatedBy?: string | null
  updatedAt?: string | null
  /** null until a policy has been saved; send it back on PUT to detect a concurrent change. */
  version?: number | null
}

export interface EligibleEvidence {
  evidenceId: string
  applicationSlug: string
  controlId: string
  framework: string
  collectedAt: string
  expiresAt: string
}

export interface ArchiveResult {
  runId: string
  mode: 'PREVIEW' | 'EXECUTE' | string
  retentionDays: number
  application?: string | null
  scanned: number
  eligible: number
  archived: number
  skipped: number
  items: EligibleEvidence[]
}

export interface RetentionRun {
  id: string
  mode: 'PREVIEW' | 'EXECUTE' | string
  triggeredBy?: string | null
  startedAt: string
  finishedAt?: string | null
  retentionDays: number
  application?: string | null
  scanned: number
  archived: number
  skipped: number
}

// ---- reusable-control (RC) dashboard — DEMO / MOCK data ---------------------

export type RcImplementationStatus = 'IMPLEMENTED' | 'NOT_IMPLEMENTED' | 'INSUFFICIENT_EVIDENCE' | 'UNABLE_TO_DETERMINE'

export interface RcFrameworkTag {
  code: string
  mappingStrength: string
  authoritative: boolean
  mappingSource: string
  validationStatus: string
}

export interface RcDashboardRow {
  evidenceId?: string | null
  evidenceName?: string | null
  /** Evidence source label, e.g. RC_DEMO_MOCK or SHAREPOINT_MOCK. */
  source?: string | null
  applicationSlug: string
  environment?: string | null
  frameworks: RcFrameworkTag[]
  rcId: string
  reusableControl?: string | null
  expectedResult: string
  actualResult?: string | null
  implementationStatus: RcImplementationStatus
  assessmentReason: string
  ruleId: string
  collectionTime?: string | null
  assessedAt: string
  auditorStatus: string
  sha256?: string | null
  version: number
  mock: boolean
  productionEvidence: boolean
  integrityState?: IntegrityState
  integrityCheckedAt?: string | null
  integrityFlagged?: boolean
  metadataComplete?: boolean
  missingMetadata?: string[]
}

export interface RcDashboard {
  total: number
  rows: RcDashboardRow[]
  applications: string[]
  frameworks: string[]
  reusableControls: string[]
  statuses: string[]
  mock: boolean
  productionEvidence: boolean
  demoLabel: string
  mappingLabel: string
}

export interface RcDashboardFilters {
  application?: string
  framework?: string
  rcId?: string
  status?: string
}

// ---- application technology baseline + drift (DEMO / MOCK profile source) ------------------------------------

export interface TechComponent {
  name: string
  version: string
  role: string
}

export interface TechBaselineView {
  id: string
  applicationSlug: string
  environment: string
  version: number
  components: TechComponent[]
  platform: Record<string, string>
  source: string
  reason: string
  capturedAt: string
  mock: boolean
  demoLabel: string
}

export interface DriftItemView {
  type: 'TECH_ADDED' | 'TECH_REMOVED' | 'VERSION_CHANGED' | 'PLATFORM_CHANGED' | string
  technology: string
  role?: string | null
  from?: string | null
  to?: string | null
  detail?: string | null
}

export interface DriftImpact {
  affectedRcs: Array<{ rcId: string; name?: string | null; reason: string }>
  coverage: Array<{ technology: string; coverage: 'REUSE' | 'DEVELOPMENT_REQUIRED' | string; evidence: string }>
  recommendation: 'PARTIAL' | 'FULL' | string
  itemPolicy: Record<string, string>
  revalidation: Array<{ applicationSlug: string; environment: string; rcId: string }>
}

export type DriftStatus =
  | 'DETECTED'
  | 'IMPACT_ASSESSED'
  | 'REONBOARDING_PLANNED'
  | 'REONBOARDING_COMPLETED'
  | 'DISMISSED'

export interface DriftEventView {
  id: string
  applicationSlug: string
  environment: string
  baselineVersion: number
  status: DriftStatus
  recommendation?: string | null
  diffHash: string
  source: string
  items: DriftItemView[]
  impact?: DriftImpact | null
  plan?: Record<string, unknown> | null
  scanId?: string | null
  createdAt: string
  updatedAt: string
  closedAt?: string | null
  mock: boolean
  demoLabel: string
}

export interface DriftCheckSummary {
  checked: number
  eventsCreated: number
  alreadyOpen: number
  noDrift: number
  skipped: number
  results: Array<{ applicationSlug: string; environment: string; baselineVersion?: number | null; outcome: string; eventId?: string | null; itemCount: number; recommendation?: string | null }>
  mock: boolean
  demoLabel: string
}

// ---- governed evidence querying (read-only, deterministic) ---------------------------------------------------

export interface EvidenceQueryRow {
  evidenceId?: string | null
  version?: number | null
  application?: string | null
  environment?: string | null
  rcId?: string | null
  rcName?: string | null
  frameworks: string[]
  source?: string | null
  collectedAt?: string | null
  sha256?: string | null
  implementationStatus?: string | null
  auditorStatus?: string | null
  integrityState?: string | null
  mock: boolean
  productionEvidence: boolean
  mappingLabel?: string | null
  note?: string | null
}

export interface EvidenceQueryCandidate {
  intent: string
  title: string
  missingSlots: string[]
  examples: string[]
}

export interface EvidenceQueryAnswer {
  question: string
  supported: boolean
  intent?: string | null
  intentTitle?: string | null
  slots: Record<string, unknown>
  answer: string
  total: number
  truncated: boolean
  rows: EvidenceQueryRow[]
  unknownNames: string[]
  closestIntents: EvidenceQueryCandidate[]
  exampleQuestions: string[]
  note: string
  readOnly: boolean
  demoLabel: string
}

export interface EvidenceQueryExample {
  intent: string
  title: string
  question: string
}
