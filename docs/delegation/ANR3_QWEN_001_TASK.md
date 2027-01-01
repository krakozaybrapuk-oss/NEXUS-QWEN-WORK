# QWEN TASK — ANR-3 Scenario Test Harness

**Task ID:** ANR3-QWEN-001  
**Status:** ASSIGNED  
**Executor:** Qwen  
**Reviewer/integrator:** ChatGPT  
**Work repository:** `krakozaybrapuk-oss/NEXUS-QWEN-WORK`  
**Work branch:** `qwen/anr3-scenario-tests`  
**Source snapshot:** `krakozaybrapuk-oss/NEXUS` branch `nexus-anr-stage1-pure-core`  
**Source snapshot base commit:** `cb42dd66f7a1c6152b53cb2ce32b93e18cdbe09f`  
**Scope:** Tests only. Do not change production code in this task.

## Workspace boundary

This is an isolated partial source snapshot, NOT the primary NEXUS repository and NOT a full Android/Gradle project. Do not recreate the full project or change unrelated files. Use the supplied sources and specification. Commit only the new ANR scenario test source and this work log. If a dependency is missing, report its exact path and stop rather than guessing.

The primary NEXUS repository must not be modified. Do not create a PR against it.

## Objective

Create a compact deterministic scenario-test suite for ANR v0.2. Exercise interactions between the five need models, model-to-core bridge, and ENERGY/AERA adapter. No new runtime architecture or production integration.

Read the ANR v0.2 specification and supplied Kotlin sources/tests first.

## Required scenarios

1. **ENERGY calm:** fresh valid evidence, available source, low urgency/cost; AERA-backed target near full. Assert parity with the actual policy/adapter, not a competing formula.
2. **ENERGY urgent:** task upper bound plus complete return/safety reserve exactly once. Missing conservative bounds must not fabricate a target.
3. **ENERGY threat trade-off:** supported inputs only; preserve distinction between adaptive reserve and hard safety floor. Do not invent a Gate API.
4. **ENERGY uncertainty/source quality:** UNKNOWN, stale, future, ambiguous or degraded evidence is not silently treated as confirmed or numeric zero.
5. **ENERGY recovery:** when urgency/threat subsides, calm target behavior returns under otherwise equivalent conditions.
6. **INTEGRITY:** stopping damage alone is not restoration; partial recovery below task-specific functional minimum remains insufficient.
7. **INFORMATION:** decision-critical uncertainty remains unmet until integrated; no universal numeric saturation/quota.
8. **COMPETENCE:** repeated success without verified transfer does not imply transfer competence.
9. **EXPLORATION:** verified, integrated useful discovery counts as progress; no high-value opportunity is not a fabricated failure or universal quota.
10. **Multi-need / UNKNOWN:** exercise a multi-need cycle through `AnrNeedModelCycleRunner`; incomplete/stale/UNKNOWN evidence must not become accepted numeric assessment evidence.

## Invariants

- Keep N (normative requirement), A (achievable), and T (current target) distinct.
- Chronic shortfall never reduces N.
- No hidden World/map/oracle access.
- DN remains final goal/action arbiter; ANR is advisory.
- Safety Gate remains independent; do not simulate/bypass it.
- Pareto annotations never remove alternatives.
- UNKNOWN is not zero, safe, absent, or confirmed threat.
- No parameter learning/consolidation.
- Identical input yields deterministic output.
- Do not modify frozen AERA Stage 0/Stage 1a or legacy NEXUS modules/UI.

## Deliverables

1. Commit actual Kotlin test source to `app/src/test/java/org/nexus/developmental/needs/anr/AnrScenarioHarnessTest.kt` (or clearly documented equivalent).
2. Update `docs/delegation/QWEN_WORK_LOG.md`: inspected/changed files, test-method mapping, exact commands, actual execution environment/results, skipped scenarios, unresolved issues, commit SHA.
3. Do not claim tests passed unless executed.
4. No production code changes. Report any API defect separately with exact symbol/path.
5. No PR against primary NEXUS.

## Test execution

This workspace has no Gradle wrapper or full Android project. Do not claim a Gradle run here. Reviewer will transplant the submitted test source into the primary checkout and run:

```bash
bash gradlew --no-daemon --max-workers=1 :app:testDiagnosticUnitTest \
  --tests 'org.nexus.developmental.needs.anr.AnrScenarioHarnessTest' \
  --rerun-tasks
```

If a separate verified full-source execution environment is available, record its provenance and exact command. Otherwise mark execution NOT RUN.

## Stop conditions

Stop and report if a scenario exposes a production defect, API cannot express a requirement, frozen/legacy code would need changing, spec conflict exists, or required dependency is absent. Do not weaken contracts to make tests pass.
