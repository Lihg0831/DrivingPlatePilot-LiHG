# Role-Agent Situation Summary Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a deterministic, role-specific situation summary to coach, school, and admin Agent results, and render it as a dedicated feedback section without weakening existing scope, history, or safety boundaries.

**Architecture:** Extend the existing `RoleAgentAnalysisResponse` with an optional immutable `RoleAgentSituation`. A server-side `RoleAgentSituationAssembler` derives status, signals, and human next actions from the already scope-filtered fact bundle and deterministic priorities; the narrative model path may only change the existing prose summary and sources. Vue renders the optional situation contract and remains compatible with older history rows.

**Tech Stack:** Java 17, Spring Boot 3.2.5, MyBatis-Plus, JUnit 5, Mockito, AssertJ, Vue 3, Element Plus, Vitest, Vue Test Utils.

---

## Context and Files

Existing role-Agent behavior lives in:

- `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`: public response record.
- `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`: deterministic priorities, evidence, recommendations, and summaries.
- `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java`: optional RAG/model summary enrichment; must not mutate situation.
- `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java` and `RoleAgentFactRows.java`: bounded facts.
- `vue/src/components/ai/RoleAgentResult.vue`: fixed result section order.

The work must preserve existing constructors or update all compile-time call sites and tests. Do not change SQL scopes, request fields, feature flags, history ownership, or Agent Tool behavior.

### Task 1: Add the response contract and deterministic situation assembler

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentSituation.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssemblerTest.java`

- [x] **Step 1: Write failing unit tests for the public situation contract.**

Cover these independent behaviors:

```java
@Test
void returnsNoDataForAnEmptyCoachFactBundle() {
    RoleAgentSituation result = assembler.assemble(
            new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"),
            RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
            new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                    List.of(), List.of(), List.of(), List.of(), NOW),
            List.of());

    assertThat(result.status()).isEqualTo("NO_DATA");
    assertThat(result.nextActions()).isNotEmpty();
}

@Test
void marksCoachRiskWhenAHighPriorityStudentExists() { /* HIGH -> RISK */ }

@Test
void marksSchoolAttentionForMediumPriorityFactsButHealthyForOnlyLowAggregates() { /* boundaries */ }

@Test
void appliesAdminDataQualityAndAiGovernanceThresholdsWithoutPersonalNames() { /* >0 ATTENTION, >=20 RISK */ }
```

Use real `RoleAgentFactBundle`, `AgentScope`, and `RoleAgentPriority` objects; do not mock the assembler's inputs. Assert bounded list sizes, no action verbs such as `提交`/`审批`/`预约`/`通知`, and no IDs or sensitive values in admin signals.

- [x] **Step 2: Run the focused test and verify it fails for the missing contract/behavior.**

Run from `springboot`:

```powershell
mvn.cmd "-Dtest=RoleAgentSituationAssemblerTest" test
```

Expected: compilation or assertion failure because `RoleAgentSituation` and the assembler do not exist yet. Fix test setup errors only; do not add production behavior before observing the expected failure.

- [x] **Step 3: Implement the minimal immutable contract.**

Create `RoleAgentSituation` as a record with:

```java
String status;
String headline;
String detail;
List<String> signals;
List<String> nextActions;
```

Normalize and bound text in the canonical constructor: status is one of `HEALTHY`, `ATTENTION`, `RISK`, `NO_DATA`; headline max 180 code points; detail max 512; at most 6 signals and 4 next actions, each max 256. Redact through `RoleAgentSensitiveDataPolicy` and copy lists immutably.

Implement `RoleAgentSituationAssembler.assemble(scope, analysisType, facts, priorities)` with no database or model dependencies:

- Empty facts -> `NO_DATA` with role-neutral missing-data feedback.
- Coach/school -> priority severity `HIGH` => `RISK`, else `MEDIUM` => `ATTENTION`, else `HEALTHY`; derive signals from existing priority evidence and counts.
- Admin `PLATFORM_PULSE` -> `HEALTHY` when aggregates exist; no aggregates -> `NO_DATA`.
- Admin `DATA_QUALITY_REVIEW` -> inspect only categories `student_without_school`, `student_without_coach`, `stale_enrollment`; count > 0 => `ATTENTION`, any count >= 20 => `RISK`.
- Admin `AI_GOVERNANCE_REVIEW` -> inspect `rag_index_status`, `ai_degraded`, `ai_request_status`; non-success/degraded/failed counts > 0 => `ATTENTION`, any relevant count >= 20 => `RISK`.

Use role/task-specific Chinese headlines, details, and human-only next actions. Do not include raw user IDs, school IDs, coach IDs, phone numbers, or executable verbs.

- [x] **Step 4: Run the focused test and verify it passes.**

```powershell
mvn.cmd "-Dtest=RoleAgentSituationAssemblerTest" test
```

Expected: all situation assembler tests pass.

- [x] **Step 5: Extend the response record and update tests/call sites.**

Add `RoleAgentSituation situation` to `RoleAgentAnalysisResponse`, preferably as the last field for clear source compatibility. Update `RoleAgentResultAssembler` response construction to accept/return situation, and update every Java test constructor call to pass either the assembled situation or `null` only where testing a lower-level legacy object. Do not let `RoleAgentNarrativeService.withNarrative` replace or discard `base.situation()`.

- [x] **Step 6: Add result-assembler integration tests before implementation changes are considered complete.**

Extend or create `RoleAgentResultAssemblerTest` cases proving:

- `ANALYZED` coach response includes `situation.status=ATTENTION` for missing recent appointment/training facts.
- `NO_DATA` response includes `situation.status=NO_DATA`.
- admin response contains only aggregate situation signals.
- narrative enrichment preserves the exact situation object while changing summary/sources.

Run:

```powershell
mvn.cmd "-Dtest=RoleAgentResultAssemblerTest,RoleAgentSituationAssemblerTest,RoleAgentNarrativeServiceTest" test
```

Expected: all focused backend tests pass.

### Task 2: Render the dedicated situation feedback in Vue

**Files:**
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Modify: `vue/src/components/ai/RoleAgentResult.test.js`

- [x] **Step 1: Write failing component tests.**

Add tests that mount `RoleAgentResult` with:

```js
situation: {
  status: 'ATTENTION',
  headline: '当前教学状态需要跟进',
  detail: '近期记录存在缺口',
  signals: ['2 名学员缺少近期记录'],
  nextActions: ['核对近期预约与培训安排'],
}
```

Assert a `data-testid="role-agent-situation"` section appears between scope and summary, renders headline/detail/signals/actions, and maps status labels. Add a `NO_DATA` case and a legacy result without `situation`; assert no render error and no situation section for the legacy case.

- [x] **Step 2: Run the focused frontend test and verify it fails.**

From `vue`:

```powershell
npm.cmd test -- RoleAgentResult.test.js
```

Expected: failure because the new section/test ID does not exist.

- [x] **Step 3: Implement the minimal presentation.**

Insert a standalone situation section after scope and before summary. Render only server-provided fields, use safe array fallbacks, and keep existing section order afterward. Add compact status classes/labels for `HEALTHY`, `ATTENTION`, `RISK`, and `NO_DATA`; ensure long signals/actions wrap and do not cause horizontal overflow. Do not calculate status in Vue and do not add identifiers to requests or routes.

- [x] **Step 4: Run the focused frontend test and verify it passes.**

```powershell
npm.cmd test -- RoleAgentResult.test.js
```

Expected: all focused component tests pass.

- [x] **Step 5: Run all frontend tests and production build.**

```powershell
npm.cmd test
npm.cmd run build
```

Expected: 10 test files / 63 existing tests plus the new assertions pass, and the production build succeeds.

### Task 3: Full integration verification and real-role acceptance

**Files:**
- Modify only if needed: focused backend/frontend files from Tasks 1-2.
- Update: `docs/superpowers/reports/2026-08-21-role-agents-acceptance.md` with evidence.

- [x] **Step 1: Run backend focused and full tests.**

```powershell
cd springboot
mvn.cmd "-Dtest=RoleAgentSituationAssemblerTest,RoleAgentResultAssemblerTest,RoleAgentNarrativeServiceTest" test
mvn.cmd test
```

Expected: focused and full suites pass with zero failures/errors.

- [x] **Step 2: Start/verify real dependencies and backend/frontend processes.**

Use the existing local MySQL, Redis, Milvus, backend, and Vite setup. Do not expose credentials in logs, screenshots, or the report.

- [x] **Step 3: Exercise one real analysis per role and inspect the returned situation.**

Use real authenticated accounts and existing role-owned tasks:

- Coach: `STUDENT_RISK_REVIEW`, verify teaching status and own-scope signals.
- School: `OPERATIONS_PULSE` or `STUDENT_PROGRESS_RISK`, verify school status and no cross-school data.
- Admin: `PLATFORM_PULSE` and `DATA_QUALITY_REVIEW`, verify aggregate-only governance status.

Also verify an empty/NO_DATA fixture if available, and confirm persisted history restores `situation`.

- [x] **Step 4: Run browser verification for desktop and mobile.**

Verify the new state section renders without console errors or horizontal overflow, and remains present after selecting a history item. Save screenshots under `output/playwright-2026-08-21/` without credentials.

- [x] **Step 5: Run diff hygiene and update the acceptance report.**

```powershell
git diff --check
```

Record test counts, real role statuses, history restoration, and any external dependency caveats in the acceptance report. Do not reset or clean unrelated user/agent changes.

- [x] **Step 6: Final review checkpoint.**

Review the final diff for scope, contract compatibility, data-boundary preservation, and frontend responsive behavior. Do not claim completion until verification output is available.
