# Package 4 Implementation Plan — 驾校端 Agent v2（教练评价/学员量/进度/学员同科复考监测与实时督促）

- **Branch**: `feat/school-agent-v2-coach-monitoring` (branched from `main` @ `bd06490`)
- **Design Spec**: `docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md` §5.4 (`AC-SC-01`, `AC-REG-01`)

## Tasks
1. **Fix `OPERATIONS_PULSE` v1 tool coverage**: Add `SCHOOL_COACH_LOAD` to `RoleAgentAnalysisType.OPERATIONS_PULSE` while preserving `GraphToolDefinitions.canonicalAnalysisType("SCHOOL_COACH_LOAD") == COACH_LOAD_REVIEW`.
2. **School Coach Quality Read Model & Collector** (`com.jiakao.ydt.mapper.SchoolCoachQualityMapper`, `com.jiakao.ydt.agent.school.SchoolCoachQualityFacts`, `SchoolCoachQualityCollector`):
   - Strict `school_id == scope.schoolId()` isolation (optional `coachId` filter for single-coach real-time events).
   - Aggregates per-coach reviews (`reviewCount`, `averageCoachStars`, `recentAverageCoachStars`, `lowStarReviewCount <= 3`, redacted `recentLowStarSnippets <= 60` chars), student counts (`total`, `active` 1–4, `graduated` 5, `stalled` >14d inactive), recent 14d trainings/hours & upcoming appointments, real exam pass rate + per-coach students with same-subject repeat exams (`attempts >= 3` or `fails >= 2` unpassed, excluding `REJECTED`), and theory mock average/pass rate.
3. **Deterministic School Coach Monitor Engine & Real-time Hook** (`SchoolCoachMonitorEngine`, `SchoolAlertMonitorService implements SchoolAlertMonitorHook`):
   - Evaluates 6 rules (`COACH_LOW_RATING`, `COACH_STUDENT_REPEAT_EXAM`, `COACH_LOW_STUDENTS`, `COACH_OVERLOAD`, `COACH_INACTIVE_TRAINING`, `COACH_STALLED_STUDENTS`).
   - Hooks into `AlertEventListener` (`CoachReviewSubmittedEvent`, `ExamResultRecordedEvent`, `StudentCoachAssignedEvent`) & `AlertScheduledMonitor` to emit `MONITOR_ALERT` to active `SCHOOL` accounts + Scheme A `auto_forward_enabled` high-severity reminder directly to the coach!
4. **School Agent v2 Prompt, Contract, Projector, Dashboard & Pipeline** (`SchoolAuthorPromptV2`, `StructuredAuthorContract`, `ToolResultProjector`, `BusinessDashboardAssembler.assembleSchoolV2`, `L2GraphExecutionPipeline.executeSchoolV2`):
   - Routes all 3 school `analysisType`s when `ai.agent.graph.school-report-version=v2` (Java POJO default `"v1"`, production default `"v2"`).
   - 5 KPI cards + 3 pure SVG charts (`教练综合达标分布` risk-segment, `教练在训学员数量分布` horizontal-bar, `教练学员评价星级排行` horizontal-bar) + highlight cards with `RemindTarget(COACH, ...)` + quickActions (`/app/exam-reg`, `/app/trainings`, `/app/users`) + 4-section Markdown report + 0-LLM empty short-circuit + `v1` rollback switch.
5. **Verification & Merge**:
   - New `SchoolAgentV2AndMonitorEngineTest` covering all 6 rules, multi-student same-subject repeat exam detection, snippet redaction, all 3 analysis types, `remindTarget`, real-time `CoachReviewSubmittedEvent` -> School alert + Scheme A auto-forward, and `v1` rollback.
   - Full backend `mvn test` + `-Xmx448m` `GoldenSetEvaluationIT` (`l2` c=4 & `supervisor` c=1) + `mvn package` + MySQL 8 `FlywayMySqlIntegrationTest` + frontend `vitest` + `vite build` -> merge `--no-ff` to `main` & push.
