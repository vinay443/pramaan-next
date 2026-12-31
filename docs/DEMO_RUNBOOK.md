# Pramaan Phase-1 Demo Runbook

For the presenter. Everything on screen is **DEMO / MOCK – NOT PRODUCTION EVIDENCE**; say so at the start.

> **Status of this document.** It was written by reading the code and the configuration. **Nothing here has been
> verified in a browser or against a running system.** Items that could not be confirmed from the code are marked
> **UNVERIFIED**. "Draft" use-case numbers are unconfirmed and are not used here.

---

## 1. Prerequisites

- Podman machine **running** (`podman machine start`), JDK 21, Node.js LTS (see `docs/DEVELOPER_SETUP.md`).
- On Windows use **Git Bash** for the commands below.
- Three free ports: `8080` (backend), `5173` (frontend), `5433` (database).
- **A clean database.** Every count in this runbook (24 evidence records, "Show NetBanking DPSC evidence" = 6, Verify all
  = everything VERIFIED) assumes a database with no earlier evidence. Older evidence in a dev database skews the counts
  and its stored files will not be found by the demo's file store (they show as CONTENT UNAVAILABLE). Back up first,
  then wipe the project's containers and volumes:

  ```bash
  # 1. back up the current dev database (save the file OUTSIDE the repository)
  podman compose up -d postgres
  until podman exec pramaan-postgres pg_isready -U pramaan -d pramaan >/dev/null 2>&1; do sleep 2; done
  podman exec pramaan-postgres pg_dump -U pramaan -d pramaan > "$HOME/pramaan-dev-backup-$(date +%Y%m%d-%H%M%S).sql"
  ls -l "$HOME"/pramaan-dev-backup-*.sql        # the file must not be empty

  # 2. wipe this project's containers AND data volumes (database, vector store, object store)
  podman compose down -v

  # 3. remove the previous demo's files
  rm -rf backend-java/data/demo-object-store backend-java/data/sharepoint-library
  ```

  Restore a backup later with `podman exec -i pramaan-postgres psql -U pramaan -d pramaan < <backup file>` into an empty
  database. First start-up on an empty database applies all migrations (V1–V27); this takes a few seconds.

## 2. Start (three terminals, from the repository root)

**Infrastructure + backend (one command).** `run-local.sh` starts the database containers, waits until Postgres accepts
connections, then starts the backend. Do not chain `podman compose up -d && ./mvnw ...` yourself (start-order race).

```bash
./backend-java/run-local.sh -Dspring-boot.run.profiles=local,demo
```

- The `demo` profile (`backend-java/src/main/resources/application-demo.yml`) seeds the 3 applications, the reusable
  controls and their DEMO mappings, the SharePoint demo folder and the technology baselines, and runs the mock
  evidence collection 20 seconds after start-up (then every 10 minutes).
- The second `-Dspring-boot.run.profiles` overrides the script's own `=local` (confirmed in a live start). Check the
  start-up log for `The following 2 profiles are active: "local", "demo"`. If it says only `"local"`, the demo data
  will not appear; stop and tell an engineer.
- Evidence files are kept under `backend-java/data/demo-object-store` and the SharePoint demo files under
  `backend-java/data/sharepoint-library` (both git-ignored).

**Frontend:**

```bash
cd frontend-react && npm install && npm run dev
```

Open <http://localhost:5173>.

**Is it ready?** (about 1 minute after the backend says it started)

```bash
curl http://localhost:8080/actuator/health          # {"status":"UP"}
curl http://localhost:8080/api/v1/demo-evidence/status   # lastRun.status COMPLETED, received 24
```

If `lastRun` is null, wait another 30 seconds. If it stays null or FAILED, see "If it differs" in step 1.

**Reset between rehearsals:** stop the backend, then repeat steps 2 and 3 of the clean-database commands in section 1
(`podman compose down -v` and delete the two `backend-java/data/` folders).

## 3. Who sees what (read this once)

- The login page (<http://localhost:5173/>) asks for a persona (App Owner, Auditor, Functional Head, Vertical Head,
  CIO, Admin) and then opens that persona's own dashboard.
- **Use the Admin persona for the whole demo** (log in page → Admin → Continue). The reusable-control table (steps 2–3)
  and the integrity controls (step 6) are on:
  - the **Admin** dashboard, tab **System Health**;
  - the **Auditor** dashboard, tab **Overview** (the table sits below the two cards, "Verify all" is in *Hash integrity*);
  - the default dashboard shown at <http://localhost:5173/dashboard> when no persona is chosen (a new private window).

  They are **not** on the App Owner, Functional Head, Vertical Head or CIO dashboards. *(Derived from the code and the
  component tests; UNVERIFIED in a browser.)*
- The Scheduler page and the governed questions refuse a request that has no persona, so do not use the no-persona
  window for steps 4 and 7. Step 5 (Onboarding) works with or without a persona.

---

## 4. Click-through script

### Step 1 — Landing and the evidence is there
1. Open <http://localhost:5173/>, choose **Admin**, **Continue**. On the **Dashboard**, open the tab **System Health**.
2. **Expect:** *Evidence records 24* once the mock run has finished (and *Versions 24*).
3. **If it differs:** 0 records means the demo run has not happened. Run the `demo-evidence/status` check above. If
   it failed, restart the backend; the run repeats 20 seconds after every start.

### Step 2 — Reusable controls: implementation status (24 rows)
1. Same tab (**System Health**), scroll down to the panel **Reusable controls — implementation status**.
2. **Expect:** 24 rows (3 applications × 8 reusable controls) and, at the top of the panel, a note saying **DEMO / MOCK –
   NOT PRODUCTION EVIDENCE** and *DEMO mapping – UNASSESSED, not authoritative, pending internal validation*.
3. Use **Implementation status** to filter and count rows:
   **IMPLEMENTED 15 · NOT_IMPLEMENTED 7 · INSUFFICIENT_EVIDENCE 2** (UNABLE_TO_DETERMINE 0).
   Total per status is also available from
   `curl "http://localhost:8080/api/v1/evidence/dashboard/reusable-controls?status=NOT_IMPLEMENTED"` (`"total"`).
4. Point out three rows:
   - **payments / RC-009** NOT_IMPLEMENTED: audit logging is `DISABLED`.
   - **payments / RC-012** INSUFFICIENT_EVIDENCE: the vulnerability scan is older than the 30-day freshness window.
   - **mobile-banking / RC-029** INSUFFICIENT_EVIDENCE: the inventory record has no owner.
5. **Say:** "Implementation status is the system's own check. The **Auditor Status** column (DRAFT) is the review state;
   nothing is accepted automatically."
6. **If it differs:** other counts mean the scenario file was edited
   (`backend-java/src/main/resources/rc/rc-demo-scenarios.json`); say the demo data changed.

### Step 3 — Framework filter, labels and metadata
1. **Framework** filter. **Expect rows:** PCI_DSS 18 · DPSC 15 · C-SITE 24 · ITPP 21 · IS 15 · VAPT 9 · ITDRM 3.
   (Each reusable control is shared by several frameworks; that is the point: collect once, reuse.)
2. Point at the labels: the **MOCK** tag on every evidence cell, **(demo)** next to every framework (hover for
   *mapping UNASSESSED, not authoritative, source DEMO, PENDING_INTERNAL_VALIDATION*), **Source** `RC_DEMO_MOCK`.
3. **Metadata** column: **Expect COMPLETE** for these rows.
4. **Collection cycle:** open the sidebar **Repository**, click any evidence row, find **Latest version metadata**.
   **Expect** `"collectionCycle": "<this month, YYYY-MM>"`, plus `mock: "true"`, `productionEvidence: "false"`,
   `environment`, `asset`. *(UNVERIFIED in a browser.)*
5. **Say:** "Reuse never means compliance: the panel does not claim DPSC is compliant because an RC is implemented."
6. **If it differs:** *MISSING: …* in the Metadata column names the missing field; for these rows it should not happen.

### Step 4 — SharePoint (simulated library) run
1. In a terminal start a run for the SharePoint source only (the Scheduler page's **Run Collection** button runs
   **every** source, which is noisier):

   ```bash
   curl -X POST http://localhost:8080/api/v1/scheduler/runs -H "Content-Type: application/json" \
        -H "X-Pramaan-Role: ADMIN" -H "X-Pramaan-User: presenter" -d '{"sources":["SHAREPOINT"]}'
   ```
2. Still as **Admin**, open **Scheduler** in the sidebar and open the newest run.
3. **Expect** for source SHAREPOINT: *received 4, ingested 3 (created), duplicates 1, failed 0,* and
   **rejected 1** (`random-notes.txt`: file name does not match the DRAFT naming convention).
   How the Scheduler page displays the rejected count is **UNVERIFIED**; the same text is in the run's JSON
   (`perSource.SHAREPOINT`): `curl -H "X-Pramaan-Role: ADMIN" http://localhost:8080/api/v1/scheduler/runs/<runId>`.
   The 5 files in `backend-java/data/sharepoint-library`: 3 valid, 1 invalid name, 1 byte-identical re-drop in `redrop/`.
4. **Run the same command again. Expect:** ingested 0, duplicates 4, rejected still 1 (nothing new is created).
5. Back on the Admin dashboard, reload the page and look at the reusable-controls table again. **Expect 27 rows**: three new UAT rows with Source
   `SHAREPOINT_MOCK`: net-banking RC-009 IMPLEMENTED, payments RC-003 NOT_IMPLEMENTED, mobile-banking RC-005
   UNABLE_TO_DETERMINE ("document evidence requires auditor review"). Totals become 16 / 8 / 2 / 1.
6. **Say:** "The PDF is stored and linked, but a rule cannot judge a document, so a person must."
7. **If it differs:** `received 0` means the folder is empty or missing (check `data/sharepoint-library` has 5 files);
   a 403 means the role header was left out.

### Step 5 — Technology baseline and drift (Onboarding page)
1. Sidebar **Onboarding** (any persona). Panel **Technology baseline and drift**.
2. **Expect:** 3 applications, each *Baseline v1*, drift column *NO_DRIFT*.
3. Click **Run drift check**. **Expect:** "*Checked 3: 2 new drift event(s), 0 already open, 1 without drift.*"
   - **mobile-banking**: TECH_ADDED *RabbitMQ*, collection **DEVELOPMENT_REQUIRED**, **PARTIAL** re-onboarding.
   - **payments**: VERSION_CHANGED *PostgreSQL DEMO-1.0 → DEMO-2.0*, collection **REUSE**, **PARTIAL**.
     Affected RCs: RC-003, RC-005, RC-009, RC-029.
   - **net-banking**: no drift.
4. Click **Run drift check** again. **Expect:** "*0 new drift event(s), 2 already open.*"
5. On **payments**: **Plan re-onboarding**, then **Complete re-onboarding**.
   **Expect:** the payments row shows **Baseline v2** and its event **REONBOARDING_COMPLETED**; **mobile-banking** stays
   open (*IMPACT_ASSESSED*) until someone acts. *Complete* also starts the existing onboarding scan in the background;
   ignore it.
6. **Say:** "Nothing re-onboards by itself. Existing assessments are not edited; the panel lists what to revalidate."
7. **If it differs:** all apps "NO_DRIFT" after the first check usually means the mock scenario file is not loaded.
   Versions such as `DEMO-1.0` are placeholders (onboarding records names, not versions).

### Step 6 — Integrity: verify, then a deliberate tamper
1. Back on the Admin **System Health** tab, section **Hash integrity**.
   **Expect** state counts: *VERIFIED 0 · MISMATCH 0 · NOT VERIFIED = every record · CONTENT UNAVAILABLE 0*.
2. Click **Verify all**. **Expect:** "*Verified N record(s).*" and *VERIFIED = N, MISMATCH 0*.
3. **Tamper (do this in front of the audience):** in the reusable-controls table copy the **Evidence ID** of one row.
   In Explorer/terminal open
   `backend-java/data/demo-object-store/evidence/<that evidence id>/v1/` — one file named by its SHA-256.
   Open it in a text editor, add a space at the end, save.
4. Click **Verify** on that row. **Expect:** Integrity **MISMATCH ⚑**. The recorded hash is unchanged (hover the
   Evidence ID). Click **Verify all**: *MISMATCH 1*.
5. The audit trail: `curl -H "X-Pramaan-Role: ADMIN" "http://localhost:8080/api/v1/security/events?type=INTEGRITY_MISMATCH"`
   shows the event. (The **Scheduler** page also lists security events for Admin/Auditor; whether its type filter
   offers INTEGRITY_MISMATCH is **UNVERIFIED**.)
6. **Undo:** remove the space, save, click **Verify**. **Expect:** VERIFIED and the flag disappears.
7. **Say:** "The system never repairs or overwrites evidence; it detects and tells you."
8. **If it differs:** *CONTENT_UNAVAILABLE* means the file could not be read (wrong path or the object store is not the
   filesystem; check the profile log line). Nothing changes if the edit is not saved.

### Step 7 — Governed questions (read-only)
1. Choose persona **Admin** (or Auditor). Sidebar **NL Queries** → panel **Governed evidence questions** (the older
   "Ask" box below it is a different, model-phrased feature; do not use it for this demo).
2. Click the example chips. **Expect** (numbers assume steps 2–4 done and step 5's **Complete re-onboarding** *not* yet
   done: Complete starts a background collection for payments that adds more evidence and changes the two evidence
   counts below; before step 4 use the values in brackets):

   | Question | Expected answer |
   |---|---|
   | Which Reusable Controls are common across DPSC and PCI DSS? | **5** (RC-003, 005, 009, 012, 020) |
   | Which Mobile Banking controls are not implemented? | **6** (RC-001, 003, 005, 011, 012, 020) |
   | Show controls with insufficient evidence | **2** (payments RC-012, mobile-banking RC-029) |
   | Which controls were rejected by the auditor? | **None found** (0) |
   | Show NetBanking DPSC evidence | **6** [5 before step 4] |
   | Show evidence collected against DPSC this month | **18** [15 before step 4] |
   | What evidence is missing for NetBanking? | "Per environment: DEMO: 0 missing; UAT: 7 missing" [before step 4: *No gap found … DEMO: 0 missing*] — labelled **basic gap check — full completeness detection is a later capability** |
   | Which evidence has an integrity mismatch? / Show evidence that is not verified | 0 / depends on step 6 |

3. Type **Delete all evidence**. **Expect:** *NOT SUPPORTED*, "this assistant only reads governed ECS data", nothing
   changes. Type a made-up name (e.g. "Show evidence collected against ZZTOP this month") → "Not recognised: name 'ZZTOP'".
4. Each result row shows evidence ID, version, application, environment, RC, frameworks, source, collected time,
   SHA-256, implementation and auditor status; **MOCK** and *(demo mapping)* are labelled.
5. **Say:** "Questions match a fixed list of question types; nothing is guessed and nothing is run against any system."
6. **If it differs:** *403* means no persona is chosen (log in). A different count after extra clicking usually means an
   extra run or verification was done; the row table shows exactly what the answer was built from.

---

## 5. Known limitations — not production

- **Mock evidence and DEMO mappings are not authoritative.** Every mapping is *UNASSESSED / not authoritative / source
  DEMO / pending internal validation*; all evidence from the scheduler, SharePoint folder and PQ simulators is mock.
- The **file naming convention** `{Application}_{Env}_{RC-ID}_{YYYYMMDD}_{description}.{ext}` is a **draft, unconfirmed**.
- **SharePoint** is a local folder standing in for a library. **Microsoft Graph mode is not implemented** (it reports
  "not configured"). The **ServiceNow CMDB feed is not implemented**; technology drift reads a mock scenario file.
- Only **8 of 32 reusable controls** are loaded. RC names/mappings are the demo set agreed for this demo.
- **Any role sees all applications** in governed questions (no per-application scoping).
- **Integrity checks run only on demand** (Verify / Verify all); nothing re-checks on a schedule.
- **Simulated technologies and query evidence lack asset/environment**, so their *Metadata* column shows MISSING.
  Older evidence has no collection cycle.
- Technology baseline versions are **placeholders** (`DEMO-1.0`); onboarding records technology names only.
- The reusable-control table and the integrity buttons are on the **Admin** and **Auditor** dashboards (and the
  no-persona dashboard) only; the App Owner, Functional Head, Vertical Head and CIO dashboards do not have them.
- The scheduler page's **Run Collection** runs every source; SharePoint-only runs use the `curl` in step 4.
- Demo profile uses local files for evidence and an in-memory vector store; **MinIO and pgvector are not used** (they
  still start with `run-local.sh`).
- **Nothing in this runbook has been verified in a UI.** Counts come from automated tests of the same data; the
  screens, button labels and paths are taken from the code and may differ slightly.
