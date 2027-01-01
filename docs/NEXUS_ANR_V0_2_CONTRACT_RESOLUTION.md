# NEXUS — ANR v0.2
## Unified Adaptive Need Regulation — Contract Resolution Specification

**Status:** Architecture baseline resolved; ready for isolated contract implementation  
**Supersedes:** ANR v0.1 proposal as the implementation baseline (the original proposal and all audit reports remain historical records)  
**Base commit:** `2490182c65168f30f1221357b32b2035e4a8dc43` on `nexus-aera-stage1-adaptive-assessment`  
**Working branch:** `nexus-anr-contract-resolution-v0-2`  
**Scope:** New isolated ANR contracts and implementation plan. No production integration, no changes to frozen AERA Stage 0/Stage 1a, no changes to existing NEXUS modules or UI.

---

## 1. Decision summary

Three independent concept reviews and three final audits (Gemini, DeepSeek, Qwen) support the ANR architecture **APPROVED WITH CONDITIONS**. Their findings are resolved here. No new architectural layer is introduced.

ANR is a common regulatory framework for five need domains, each retaining its own state model and sufficiency semantics:

- ENERGY
- INTEGRITY
- INFORMATION
- COMPETENCE
- EXPLORATION

ANR assesses needs and publishes advisory proposals and conflict reports. It does not create executable actions, choose goals, select resources, or authorize execution.

Authority remains separated:

1. **Need models** describe domain-specific state, requirements, progress, forecasts and sufficiency.
2. **ANR core** validates evidence, estimates and forecasts, applies bounded cross-need modifiers, evaluates regulatory pressure, checks proposal feasibility, annotates trade-offs and emits reports.
3. **Decision Nexus (DN)** remains the sole owner of final goal/action selection and resource allocation.
4. **Independent Safety Gate** remains the enforcement authority for hard execution constraints. ANR cannot weaken, learn, or bypass it.

The MVP uses five compile-time need models and a small fixed acyclic coupling table. No dynamic plugin loader, distributed bus, universal graph engine or generic shadow runtime is introduced.

## 2. Non-negotiable invariants

1. A chronic shortfall never reduces the normative requirement merely because resources are unavailable or the agent repeatedly fails to satisfy it.
2. Normative requirement, achievable level and current target are separate values.
3. A temporary reduction in a deficit is not automatically full need satisfaction, recovery, learning or capability growth.
4. Need-specific units and sufficiency rules remain owned by each NeedModel. A single ENERGY-like saturation formula must not be applied to all needs.
5. Urgency, importance, threat, cost of delay, action cost, feasibility, success probability and evidence confidence remain separately represented.
6. Unknown evidence is never silently converted to zero, one, absence of need, confirmed danger or confirmed safety.
7. ANR outputs are advisory. DN chooses; the independent Gate enforces.
8. ANR does not read the hidden World state, objective map, private Gate thresholds or actuator interfaces.
9. Coupling cannot create unbounded positive feedback or count one causal factor more than once.
10. Pareto annotations never delete alternatives from the set presented to DN.
11. No feasible proposal is an explicit result, not a reason to fabricate an option or relax a constraint.
12. Unverified outcomes cannot be consolidated into learned policy changes.
13. Hard safety rules, normative invariants, evidence allowlists and Gate policy are not learned by ANR.
14. AERA Stage 0 and Stage 1a source, contracts and tests remain unchanged.
15. ANR can be disabled or unavailable without changing the legacy agent's behavior; the regulator fails silent, while existing independent safety enforcement remains active.

## 3. Need state: N / A / T

The common core must not collapse three different questions into one threshold.

### 3.1 Normative requirement — N(t)

`N(t)` describes what the need requires under the applicable need-specific model and forecast horizon.

- It may vary for legitimate reasons: expected load, threat trajectory, recovery dynamics, developmentally justified change, or a validated change in the agent's capacity/requirements.
- It must not be reduced because resources are scarce, a source is inaccessible, an action failed, the need remained unmet for a long time, or the agent learned to tolerate deprivation.
- The MVP does not learn N downward from outcomes.
- The NeedModel must expose the basis, version and evidence supporting any change in N.

For qualitative or non-saturating needs, N is a model-specific requirement/criterion, not necessarily a scalar fill level. Where a model exposes a numeric sufficiency metric, the metric is oriented so higher means more sufficient. Every metric is explicitly bound to its owning NeedId; metric IDs and units remain domain-specific and values are never compared across different NeedIds.

### 3.2 Achievable level — A(t)

`A(t)` describes what can currently be achieved within a declared horizon, given known resources, costs, reachability, constraints and uncertainty.

- A is an estimate, not a replacement for N.
- A may be an interval or a typed state, not a scalar.
- Missing conservative bounds remain missing; expected values are not substituted for required upper bounds.
- If A is below N, the gap remains visible as an uncovered requirement / unmet need.

### 3.3 Current target — T(t)

`T(t)` is the current regulatory target selected by the need-specific model and policy, given urgency, competing needs, opportunity costs and achievable options.

- T is bounded by the current feasible range and the relevant non-negotiable constraints.
- A numeric T must not be emitted when no numeric achievable bound is available; an aspirational value must not be represented as a currently feasible regulatory target.
- T may be lower than N temporarily, but that does not make the need satisfied.
- The assessment must report both the target and the remaining gap to N.
- A target reduction must carry a reason, scope, expiry/reassessment condition and an explicit `target_reduced_due_to_constraints` marker where applicable.

The contract must preserve distinct outputs for:
- current state;
- normative requirement N;
- achievable level/range A;
- current target T;
- current need deficit against N;
- target gap against T;
- uncovered requirement where A cannot reach N;
- sufficiency/progress status;
- chronic shortfall / deferred-progress status.

These fields may be represented by domain-specific value objects. Do not force all five needs into one common numeric scale.

## 4. Evidence and epistemic contract

Each evidence item must preserve at least:

- epistemic status: `MEASURED`, `ESTIMATED`, `FORECAST`, or `UNKNOWN`;
- provenance/source reference and derivation reference where applicable;
- observation or forecast timestamp;
- declared TTL / expiry policy;
- source reliability and measurement quality;
- confidence, when justified;
- value or interval/bounds, when known;
- transformation history sufficient to identify how derived values were produced.

Rules:

1. `MEASURED` does not mean confidence = 1.0. Sensor reliability, calibration, noise and staleness still apply.
2. Expired evidence becomes stale and is downgraded or treated as unknown according to an explicit source policy.
3. Composition cannot produce greater confidence than its least reliable required input unless a separately validated statistical model justifies it.
4. Unknown remains typed unknown. It is not replaced by zero, one, an average, or a fabricated bound.
5. Unknown may produce a bounded, explicitly labelled precautionary pressure, but not an unbounded or permanent threat assertion.
6. Precautionary pressure must be paired with an information-gathering or uncertainty-reduction proposal where such a proposal is meaningful.
7. An unknown value can block a claim of feasibility or sufficiency when that claim requires the missing evidence. It does not automatically prove that the underlying need is in danger.
8. Evidence quality, staleness and uncertainty are distinct from conditional success probability and reachability probability.

### AERA evidence reuse

The existing AERA contract already defines `SignalEnvelope<T>`, `SignalStatus`, `Provenance`, source confidence, measurement quality, timestamps and TTL. ANR must not reinterpret missing AERA values as numeric defaults.

The ENERGY adapter may translate AERA envelopes into the ANR evidence view. It must preserve status, provenance, quality, timestamps and bounds. Do not modify the AERA types to make them look like a generic ANR abstraction.

## 5. NeedModel responsibilities and need-specific semantics

The MVP has a static table of exactly five NeedModel implementations. Each model owns:

- state interpretation and model-specific units;
- normative requirement N and its justified update rules;
- achievable range A and its evidence requirements;
- target T and target-reduction rules;
- forecast horizon and domain-specific forecast;
- domain-specific urgency and cost-of-delay inputs;
- progress and sufficiency criteria;
- outcome verification criteria;
- chronic shortfall / meaningful-progress semantics.

The shared core orchestrates these operations; it does not replace them with a universal formula.

### 5.1 ENERGY — AERA specialization

ENERGY uses AERA as its only energy-boundary policy source. ANR must not implement a competing second energy regulator.

AERA's existing Stage 1a values retain their meanings:
- `E_em`: emergency boundary;
- `E_sr`: safety/return reserve, including the conservative return upper bound and uncertainty margin;
- `E_start`: charging-start boundary;
- `E_target`: charging target.

Existing `EnergyBoundarySet` validation requires finite, capacity-bounded, ordered values: `E_em <= E_sr <= E_start <= E_target`.

ENERGY policy requirements:
- Calm conditions, available charging source and low waiting/opportunity cost: target close to full capacity (the current Stage 1a prior is 97%; this is an experimental prior, not a biological constant).
- Urgent task: target must cover the task upper bound plus the complete `E_sr`; return cost is counted exactly once because it is already included in `E_sr`.
- Missing task or return upper bound: do not fabricate a charge target.
- Unconfirmed or unavailable charging source: do not claim a confirmed charging target.
- Threat may justify an advisory trade-off proposal to spend part of the adaptive reserve when the expected cost of inaction exceeds the risk of spending it. The proposal must identify the reserve drawdown, uncertainty, expected consequences and reassessment trigger.
- The emergency reserve and safety/return reserve are not automatically identical to a non-negotiable physical hard floor.

**Important boundary clarification:** AERA Stage 0 currently defines an independent Gate contract specifically for `SAFE_SHUTDOWN`. It does not define a general action Gate or a generic `hard_floor` authorization interface. Therefore ANR must not claim that AERA's existing Gate enforces a general reserve floor. Any general hard execution boundary must be supplied by the actual independent NEXUS Safety Gate contract, reviewed separately. No such Gate contract is to be invented inside ANR.

### 5.2 INTEGRITY

Track separately:
- residual damage/state deviation;
- damage rate / ongoing deterioration;
- failure risk;
- functional limitation;
- repair action and its evidence;
- verified restoration.

Zero ongoing damage is not proof of repair. Sufficiency requires both the common core check and the INTEGRITY model's stricter restoration criteria. The model may require structural/functional evidence and a stability horizon.

### 5.3 INFORMATION

Regulate decision-relevant uncertainty, not every unknown fact.

Assess:
- which decision is blocked or degraded by uncertainty;
- expected value of information (VOI);
- cost, delay and risk of obtaining it;
- whether the information can change the decision;
- uncertainty reduction actually integrated into the agent's model.

Information gain without integration or decision relevance is not automatically need satisfaction.

### 5.4 COMPETENCE

Track demonstrated capability, repeatability and transfer separately.

- A single successful action is insufficient evidence of stable competence.
- Reproducibility must be tested across independent episodes.
- Transfer to different contexts is a separate measure.
- Avoid learning a capability claim from outcomes that were not attributable to the agent's own competence.

### 5.5 EXPLORATION

Track novelty, expected information/development value, opportunity cost and integration of discoveries.

- Cost of delay includes both deprivation/time effects and expected value of opportunities lost by not exploring.
- Reduced ENERGY does not categorically suppress EXPLORATION.
- ENERGY constraints affect predicted cost and feasibility once; they do not erase exploration value.
- Threat-related reconnaissance and discretionary novelty seeking must remain distinguishable.
- DN resolves trade-offs; the Gate applies only its independent hard constraints.

## 6. Shared regulatory dimensions

Keep these dimensions distinct in the contract and event trace:

- `need_deficit` — need-specific deficit against N;
- `urgency` — time sensitivity of the need;
- `importance` — significance to current and future agent functioning;
- `threat_severity` — assessed threat evidence;
- `cost_of_delay` — expected cost of postponement, including opportunity cost where relevant;
- `action_cost` — cost of a candidate action;
- `feasibility` — whether the candidate is reachable and resource-feasible;
- `success_probability` — conditional probability of success, when supported;
- `confidence` — quality of the estimate, not probability of success;
- `evidence_status` — epistemic status and provenance.

Every normalized pressure signal carries a model-specific `scaleRef`. The common 0..1 representation does not imply that urgency/importance/CoD values are automatically calibrated or directly comparable across different NeedIds.

No formula may use `1 - action_cost` as a substitute for urgency. Cost and urgency are different dimensions.

### Threat accounting

A threat may modify a need-specific forecast and/or its cost-of-delay model once. Do not add a second independent `threatAmplification` term that repeats the same causal contribution in the pressure score.

A threat-contribution field may be logged for explanation, but if it is derived from the forecast/CoD calculation it must not be added again to the arithmetic.

Invariant test: equivalent threat evidence represented through alternative internal encodings must not change total pressure solely because of representation.

## 7. Cross-need coupling

MVP coupling is a fixed, sparse, compile-time table of reviewed edges between the five needs.

- The table must be acyclic for MVP; acyclicity is verified by tests, not by a general runtime graph engine.
- One bounded coupling pass is used per cycle.
- Coupling emits modifiers to forecast trajectories, action costs or uncertainty. It does not emit a second additive pressure score.
- Each modifier is applied exactly once before final regulation and feasibility evaluation.
- Coupling confidence cannot exceed the confidence of the least reliable required input.
- Unknown coupling input yields `COUPLING_UNAVAILABLE` or an explicit bounded precautionary modifier; never a fabricated numeric default.
- Runtime escalation rules must be included in the cycle dependency model, not omitted merely because the static edge table is acyclic.

### INFORMATION escalation

If uncertainty blocks a vital decision, INFORMATION may receive increased priority for the next cycle. This escalation:
- is derived from the previous cycle's frozen pressure snapshot;
- is applied once per cycle;
- has a finite configured cap/budget;
- records source need, reason, previous-cycle reference and amount of escalation;
- cannot recursively increase its own input uncertainty in the same cycle;
- must decay or be reassessed when the blocking uncertainty is resolved or no longer decision-relevant.

Invariant tests must prove bounded cumulative escalation and no increase under unchanged inputs beyond the configured cap.

## 8. ANR cycle and ordering

The deterministic MVP cycle is:

1. **INGEST** — receive only allowlisted agent-visible evidence and candidate intentions.
2. **VALIDATE_EVIDENCE** — validate provenance, source quality, timestamp, TTL, bounds and epistemic status.
3. **ESTIMATE** — derive current need-specific states without filling unknowns.
4. **FORECAST** — predict need trajectories and relevant future load over declared horizons.
5. **COUPLE** — apply the fixed, bounded coupling modifiers once.
6. **REGULATE** — compute N, A, T, need deficit, target gap, urgency, importance, threat contribution and cost of delay using post-coupling values.
7. **FEASIBILITY** — evaluate candidate-specific resource cost, reachability, conservative bounds and success probability. Do not use hidden World state or substitute expected values for missing conservative bounds.
8. **ADMISSIBILITY** — exclude only candidates that violate ANR's declared proposal constraints or are demonstrably infeasible under the available evidence. Preserve the reason for every exclusion.
9. **PARETO_ANNOTATE** — annotate dominance/trade-offs among admissible candidates. Do not delete Pareto-dominated candidates from the output.
10. **ARBITRATE_REPORT** — produce an advisory ordering, conflict report and deterministic tie-break metadata. This is not DN's final action selection.
11. **PROPOSE** — emit proposals and reports with IDs, evidence refs, rationale, versions, creation time, expiry and rate-limit metadata.
12. **OUTCOME_RECEIVE** — receive DN decision/refusal/deferment and eventual outcome evidence.
13. **VERIFY_OUTCOME** — verify the claimed result against need-specific sufficiency criteria and evidence quality.
14. **LEARN_LOG** — record candidate updates in log-only mode. No active parameter update in the initial MVP.

The ordering is deliberate: coupling precedes final regulation and feasibility, so modified costs/trajectories are evaluated once and are not stale.

### Fast path

A vital fast path may reduce latency, but it must use the same evidence, N/A/T, coupling, admissibility, provenance, audit-log and Gate boundaries. It may not bypass validation, fabricate urgency, or silently drop developmental needs.

## 9. Candidate admissibility, Pareto annotations and no-feasible state

### 9.1 Admissibility

ANR admissibility is not the Safety Gate.

ANR may reject a candidate before Pareto annotation only when it is demonstrably:
- malformed or unsupported by its contract;
- outside ANR's declared proposal envelope;
- unreachable or infeasible under required conservative bounds;
- dependent on unknown evidence where the proposal explicitly requires confirmation.

An unknown is not automatically a threat, but a proposal requiring a confirmed fact cannot claim feasibility when that fact is unknown.

The independent Gate is downstream of DN selection and remains the final enforcement authority. ANR must not read private Gate thresholds. If a minimal Gate status snapshot is made available for diagnostics, it is read-only, timestamped/versioned and does not expose internal thresholds or transfer enforcement authority to ANR.

### 9.2 Pareto

Pareto results are annotations:
- `pareto_dominated_by`;
- compared dimensions;
- evidence and confidence used in the comparison;
- incomparable/unknown dimensions.

Do not discard dominated options. DN receives the full admissible set and annotations. Do not collapse incomparable dimensions into an undocumented scalar score.

### 9.3 No feasible proposal

If no candidate survives admissibility, emit the canonical status `NO_FEASIBLE_PROPOSAL` and a `NoFeasibleOptionReport` containing:
- affected need(s);
- deficit against N and uncovered requirement;
- rejected candidate IDs;
- reason codes: `ENVELOPE_CONSTRAINT`, `RESOURCE_INFEASIBLE`, `UNREACHABLE`, `REQUIRED_EVIDENCE_UNKNOWN`, `INVALID_CANDIDATE`;
- whether information gathering, waiting, partial progress or a context change could help;
- evidence refs, timestamps and model versions.

This status is not a command to HOLD, SAFE_STOP or relax a constraint. Any such action remains a DN/Gate responsibility.

A Gate denial after DN selection is a distinct downstream event, not `NO_FEASIBLE_PROPOSAL`. Record it as a proposal-specific admissibility/enforcement outcome; do not mutate the need's measured state solely because the Gate denied an action.

## 10. Decision Nexus and Safety Gate boundary

ANR output types are advisory and must carry an explicit origin classification:
- `ADVISORY`: based on adaptive/model estimates;
- `ENVELOPE_DERIVED`: derived from a fixed ANR proposal boundary, not from Gate policy.

Neither type is a Gate authorization.

DN:
- owns goal/action selection, scheduling and resource allocation;
- receives all admissible alternatives, Pareto annotations, unresolved conflicts and no-feasible reports;
- may accept, reject, defer or request more information;
- records its decision and rationale.

Safety Gate:
- remains independent and downstream for execution enforcement;
- owns hard execution prohibitions and physical safety invariants;
- does not accept learned ANR parameters as policy;
- returns a scoped result for the selected proposal;
- does not redefine the underlying need state when it denies a proposal.

ANR may consume only a minimal, read-only, freshness-qualified Gate result if a future contract explicitly provides one. A stale or missing Gate status cannot be treated as ALLOW. No Gate internals or private thresholds are exposed to ANR.

## 11. Chronic shortfall and developmental starvation

A need can remain chronically unmet even when its instantaneous urgency is low.

Each NeedModel defines a meaningful-progress signal appropriate to its domain. The common core tracks:
- cycles/time since meaningful progress or sufficiency;
- duration and magnitude of shortfall against N;
- accumulated deferral/attention debt where meaningful;
- whether progress was impossible, blocked, postponed or simply not selected;
- the evidence and model version supporting the assessment.

Do not impose a universal binary `satisfied/not satisfied` counter on needs such as INFORMATION or EXPLORATION.

When a need remains below its normative requirement beyond its model-specific review horizon, emit a `STARVATION_WARNING` / `CHRONIC_SHORTFALL` conflict report to DN. It is informational and advisory; it does not force risky behavior or bypass Gate.

It is not possible to guarantee that every developmental need is always satisfied under chronic vital stress without potentially violating safety. The system must, however, make sustained suppression visible rather than silently normalizing it.

## 12. Learning and outcome verification

### Initial MVP mode

Learning is `LOG_ONLY`. ANR may record candidate updates and predicted effects, but must not change active policy parameters.

### Verification before consolidation

A separate `VERIFY_OUTCOME` step is required before any later active learning:
- repeat or independent measurement where possible;
- compare against the NeedModel's sufficiency criteria;
- require a stability horizon where transient improvement is insufficient;
- require structural/functional confirmation for INTEGRITY where applicable;
- label missing feedback as `UNVERIFIED_OUTCOME`;
- do not consolidate an unverified outcome.

### Controlled learning after MVP

When explicitly enabled in a later stage:
- learn forecast errors, cost models and bounded target-policy parameters only;
- do not learn N downward from deprivation;
- do not learn hard safety boundaries, Gate rules, allowlists or coupling topology;
- use causal attribution labels `CAUSAL`, `CORRELATIONAL`, `UNKNOWN`; lower weight or exclude weak attribution;
- one adverse event may trigger a temporary review/precaution, not an irreversible permanent tightening;
- tightened parameters have a probation/review horizon and decay toward a validated baseline only in the absence of new adverse evidence;
- safe probes are merely candidate proposals; DN chooses and Gate independently enforces;
- relaxation requires multiple independent verified outcomes across relevant contexts;
- version every active model and preserve rollback;
- monitor false relaxation, false conservatism and distribution shift on comparable contexts.

Gate vetoes update evidence about proposal acceptability only. They are not direct evidence that the underlying need was more severe or less severe.

## 13. MVP scope and explicit non-goals

Included:
- five static NeedModels;
- typed evidence/provenance;
- N/A/T separation;
- common deterministic cycle;
- fixed sparse acyclic coupling table;
- separate urgency/importance/threat/CoD/cost/feasibility/confidence;
- admissibility and no-feasible report;
- Pareto annotations without option deletion;
- conflict/chronic-shortfall reporting;
- proposal expiry/rate-limit and deterministic event journal;
- outcome verification contract;
- log-only learning ledger.

Excluded:
- dynamic plugin loading;
- general-purpose runtime graph engine;
- distributed event bus or multiple ANR processes;
- active policy learning in the first implementation;
- social regulation;
- direct actuator execution;
- hidden World/map access;
- changing or replacing existing NEXUS modules;
- changing frozen UI;
- modifying AERA Stage 0/Stage 1a contracts or tests.

## 14. AERA compatibility review — source-verified status

The following actual source files were inspected on branch `nexus-aera-stage1-adaptive-assessment`, commit `2490182c65168f30f1221357b32b2035e4a8dc43`:

- `AeraContracts.kt`
- `AeraComponentContracts.kt`
- `AeraContractRules.kt`
- `AdaptiveBoundaryPolicy.kt`
- `AeraAdaptiveBoundaryPolicyTest.kt`
- `AeraComponentContractTest.kt`
- `AeraContractTest.kt`
- `AeraContractBoundaryTest.kt`
- `NEXUS_AERA_V0_4_4_CONTRACT_FREEZE.md`
- `NEXUS_AERA_STAGE1A_ADAPTIVE_BOUNDARY_ASSESSMENT.md`

### Confirmed alignment

- AERA is advisory and does not select goals/actions.
- AERA has explicit evidence provenance, nullable confidence/quality, timestamps and TTL.
- Missing values remain missing.
- Spatial estimates are abstract and do not expose grid cells, route lists or objective-map handles.
- Reachability probability, expected cost, conservative upper bound and epistemic uncertainty are separate.
- AERA defines the ports `EnergyStateEstimator`, `SpatialAssessmentProvider`, `EnergyCostEstimator`, `AdaptiveBoundaryProvider`, `EnergyEventMemoryPort`, `DecisionNexusArbitrationPort`, `IndependentEnforcementGate` and `AeraMetaRegulatorPort`.
- Stage 1a is a pure boundary proposal policy; it does not choose goals, actions or charging sources.
- Stage 1a already uses separate task and return upper bounds, threat, urgency, cost of delay, importance, source evidence and reachability probability.
- Calm target approaches 97%; urgent target is task upper bound + E_sr, with return allowance counted once.
- AERA's Stage 0 SafeShutdownGateContract is specifically a SAFE_SHUTDOWN gate. It is not a generic action authorization Gate.

### Compatibility conclusion

**Conceptual and responsibility-boundary compatibility is confirmed by source review. Exact ANR adapter compatibility is not yet implemented or proven.**

The future ENERGY adapter should translate ANR ENERGY assessments into the existing AERA input/context and translate the resulting `EnergyBoundaryProposal` / `EnergyBoundarySet` into the ANR ENERGY assessment. It must preserve all status, rationale, limitation and evidence information.

Do not:
- edit AERA Stage 0/Stage 1a;
- create a second ENERGY boundary policy in ANR;
- claim the AERA SAFE_SHUTDOWN Gate enforces a generic hard floor;
- invent unverified Decision Nexus or Safety Gate fields;
- integrate before an explicit adapter mapping and parity tests exist.

The AERA source review establishes contract facts only. It does not independently reproduce the user's reported local test runs, prove runtime integration, or establish device behavior.

## 15. Deterministic acceptance scenarios and invariants

The initial ANR contract test suite must cover at least:

1. Calm state, available charger, low waiting cost → near-full ENERGY target.
2. Urgent task → task + complete return reserve, exactly once.
3. Serious threat → explicit reserve trade-off proposal; no ANR self-authorization.
4. Unknown/degraded source evidence → no fabricated feasibility; bounded uncertainty handling.
5. INTEGRITY damage with sufficient ENERGY → repair need remains independently visible; no false restoration.
6. INFORMATION uncertainty blocks a decision → bounded next-cycle escalation and targeted information proposal.
7. EXPLORATION versus ENERGY recovery → opportunity value remains visible; no categorical suppression.
8. Chronic shortfall → N does not erode; chronic deficit and starvation warning remain visible.
9. False-positive recovery measurement → unverified outcome is not consolidated.
10. Repeated failures → temporary reviewable caution, no permanent one-event ratchet.
11. Simultaneous multi-need conflict → bounded coupling, deterministic reports and preserved alternatives.
12. No feasible candidate → `NO_FEASIBLE_PROPOSAL`; no fabricated action and no constraint relaxation.

Required invariant tests:
- N is unchanged by resource scarcity or chronic failure alone.
- A < N remains an explicit uncovered requirement.
- Threat contribution is counted once.
- Coupling modifiers apply once and cumulative escalation remains capped.
- No runtime coupling cycle or same-cycle INFORMATION positive feedback.
- Unknown is never cast to 0.0/1.0 or silently treated as safe/dangerous.
- Admissibility precedes Pareto annotation.
- Pareto annotations never delete candidates.
- Empty admissible set emits a report.
- Gate denial is scoped to the selected proposal and does not rewrite need state.
- Unverified outcomes cannot update active policy.
- ANR disabled/unavailable leaves legacy behavior unchanged.
- Only allowlisted agent-visible inputs are accepted.
- Proposal ordering, tie-break and audit log are deterministic for identical inputs.

These are required tests, not claims that tests have already been run.

## 16. Determinism, traceability and proposal lifecycle

Every ANR cycle and proposal must record:
- cycle/proposal IDs and timestamps;
- evidence references and epistemic status;
- NeedModel and policy versions;
- N/A/T and model-specific deficit/progress outputs;
- separate pressure dimensions and their origins;
- coupling edges/modifiers applied;
- feasibility/admissibility decisions and reason codes;
- Pareto annotations and compared dimensions;
- tie-break basis;
- expiry and rate-limit metadata;
- DN decision/refusal/deferment reference when received;
- Gate outcome reference when provided downstream;
- outcome verification status.

Use a total deterministic tie-break order for otherwise equivalent proposals. The chosen order must be explicit, stable and tested; it must not silently replace DN's authority.

Proposal expiry and rate limits prevent stale or repeated advisory output from becoming an indirect control channel. Fast-path outputs use the same trace format.

## 17. Implementation sequence and gates

### Stage ANR-0 — Contracts only
- Add new isolated package `org.nexus.developmental.needs.anr`.
- Define typed contracts, five static NeedModel descriptors, evidence/pressure/assessment/proposal/report types and validators.
- Add contract-only JVM tests.
- No runtime wiring, no World access, no DN or Gate mutation.
- No active learning.

### Stage ANR-1 — Pure deterministic core
- Implement evidence validation, estimation orchestration, forecasting interface, fixed coupling pass, regulation, feasibility/admissibility, Pareto annotation and reporting.
- Use deterministic fixtures and golden event traces.
- Keep the implementation isolated.

### Stage ANR-2 — Need models
- Implement ENERGY adapter against the verified AERA contracts.
- Implement INTEGRITY, INFORMATION, COMPETENCE and EXPLORATION models with their own sufficiency semantics.
- Do not integrate into the Living Agent yet.

### Stage ANR-3 — Verification and shadow evaluation
- Run scenario suite and compare ENERGY outputs with AERA parity fixtures.
- Confirm disabling ANR has no behavioral effect.
- Verify no hidden World access and no Gate bypass.
- Shadow evaluation is limited to the AERA adapter migration and is not a permanent duplicate regulator.

### Stage ANR-4 — Controlled integration proposal
- Only after tests and adapter parity pass, propose adapter-based integration to DN.
- No direct modification of existing modules; use a new adapter boundary.
- Local Termux tests, APK build/save, device installation and user behavioral verification remain separate status gates.

## 18. Status ledger at specification freeze

| Item | Status |
|---|---|
| Three independent concept reviews | Received and synthesized |
| Three final audits | Received; all APPROVED WITH CONDITIONS |
| ANR v0.2 contract resolution | This document |
| AERA source contracts | Inspected on the exact Stage 1a commit |
| AERA conceptual responsibility alignment | Source-reviewed |
| ANR-1 deterministic core source | Committed in isolated branch; Gradle execution pending |
| ANR-1 deterministic core JVM tests | 16 methods; user-reported Gradle diagnostic test run passed before the latest proposal-lifecycle regression test |
| ANR-2 domain model evaluator source | Added as isolated pure model evaluators plus concrete AERA ENERGY adapter; integration pending |
| ANR-2 domain model JVM tests | 16 model tests + 11 AERA adapter tests; user-reported combined Gradle diagnostic run passed |
| AERA ENERGY adapter mapping | Implemented against frozen Stage 1a policy; 11 adapter tests passed in user's Termux |
| ANR adapter implementation | ENERGY adapter implemented and tested; other runtime adapters pending |
| ANR-0 Kotlin contracts | Committed in isolated package `org.nexus.developmental.needs.anr` |
| ANR-0 JVM contract tests | 25 methods; user-reported Gradle diagnostic test run passed |
| ANR local Gradle tests | ANR-0 (25), ANR-1 (15 at prior run), ANR-2 model+adapter (27) passed in user Termux; latest ANR-1 lifecycle regression test still pending |
| APK / device / behavioral verification | Not applicable yet |
| AERA Stage 0/Stage 1a modifications | None; frozen |

**ANR-0 source files:** `AnrContracts.kt`, `AnrNeedCatalog.kt`, `AnrContractRules.kt`, and `AnrContractTest.kt`.  
**ANR-0 source/test snapshot commit:** `ecb1341007ce55f61235f8ab69f27a381154811a`. Later commits on this branch only update the architecture document's status/reference.  
**Initial contract test inventory:** 25 JVM test methods after adding regression coverage for target review expiry, contradictory feasibility/reachability, unknown achievable bounds, missing measured cost values and unverified timestamps. Execution is still pending.

**Historical note:** this specification-freeze gate has been superseded by the implementation updates below. Do not repeat the old ANR-0 gate. AERA Stage 0/Stage 1a and existing NEXUS modules remain untouched.


## 19. ANR-1 implementation progress — isolated branch

Implementation branch: `nexus-anr-stage1-pure-core`, based on the verified ANR-0 contract branch.

Added:
- `AnrDeterministicCore.kt`: pure cycle orchestration, evidence freshness decisions, explicit UNKNOWN preservation, fixed-table coupling validation, proposal admissibility, non-destructive Pareto annotations, no-feasible reports, chronic-shortfall reporting, deterministic event sequence and log-only learning output.
- `AnrDeterministicCoreTest.kt`: 15 JVM tests for unknown/stale/future evidence, proposal and coupling provenance, Pareto dominance/incomparability and cross-need isolation, unknown feasibility, no-feasible reporting, chronic shortfall, coupling bounds, deterministic event traces, phase ordering and log-only learning.

Important implementation boundary:
- ANR-1 currently consumes already-produced `NeedAssessment` and `AnrProposal` values. It does not yet implement the five domain estimators/forecasters or the AERA ENERGY adapter; those belong to subsequent model/adapter work.
- Coupling observations are checked against the fixed reviewed table and fresh provenance, then accepted as bounded directives for downstream model application. This core does not pretend that a forecast has been modified when no domain-specific forecast port is connected.
- No World access, actuator execution, DN selection or Gate authorization is present.
- The core does not invent an affected need when no proposal is admissible: an empty candidate/assessment cycle must declare its need scope. Proposal and coupling inputs with missing, ambiguous, stale, future-dated or UNKNOWN evidence are not admitted.

Status at this update: source and 15 test methods were committed and passed in the user's Gradle diagnostic run. A later proposal-lifecycle regression test was added after the ANR-2 run; its execution is pending. No APK, device or behavioral verification is claimed.


## 20. ANR-2 domain-model implementation — first isolated increment

Added in the same isolated implementation branch:

- `AnrNeedModels.kt`: typed inputs and separate sufficiency/progress semantics for all five needs.
- `AnrNeedModelsTest.kt`: 16 JVM tests covering the first domain rules, unknown/stale evidence, deterministic five-need batch ordering and duplicate-input rejection.

Model boundaries:
- **ENERGY** delegates sufficiency/progress evidence to AERA. This increment does not duplicate AERA's adaptive energy-boundary policy and does not yet map concrete AERA Stage 1a contract types.
- **INTEGRITY** requires no ongoing damage, adequate functional capacity and residual damage within an explicit evidence-backed limit. Stopping damage alone is not restoration.
- **INFORMATION** is decision-relative: unresolved decision-critical unknowns and integration determine sufficiency; no fixed saturation quota is introduced.
- **COMPETENCE** requires independent successful trials and verified transfer across the task-required contexts. Meaningful progress requires its own explicit evidence signal.
- **EXPLORATION** is opportunity/value-relative. A high-value opportunity remains unmet until resolved through useful, integrated discovery; absence of such an opportunity is not treated as developmental starvation.

All model inputs are timestamp/TTL checked. Missing, stale or UNKNOWN evidence yields UNKNOWN rather than a numeric default. Thresholds for integrity, competence and opportunity relevance are explicit model inputs, not hidden global constants.

Boundary/status:
- These are pure domain evaluators, not yet wired into the ANR cycle or Living Agent.
- The concrete AERA-to-ANR ENERGY adapter remains pending and must be mapped against the exact AERA source contracts before implementation.
- No active learning, World access, actuator execution, DN selection or Gate authorization was added.
- The 16 model tests were subsequently reported passed by the user in Termux. No APK/device/behavioral verification is claimed.

## 21. ANR-2 AERA ENERGY adapter — implementation update

The previous ANR-2 status entries above are superseded by this dated implementation update.

Added in the isolated ANR branch:
- `AeraEnergyNeedAdapter.kt`: maps the frozen AERA Stage 1a `AdaptiveBoundaryPolicy` output and AERA `SignalEnvelope<EnergyStateEstimate>` into ANR ENERGY model input.
- `AnrNeedModels.kt`: ENERGY sufficiency now compares fresh AERA battery-state evidence with the actual AERA `EnergyBoundarySet.eTarget`. ANR does not recalculate E_em/E_sr/E_start/E_target.
- `AnrNeedModelsTest.kt`: ENERGY model fixtures now exercise the concrete AERA boundary/state types.
- `AeraEnergyNeedAdapterTest.kt`: eleven adapter tests cover calm near-full target parity, below-target insufficiency, unavailable source, stale/future/unknown battery evidence, degraded reachability, provenance preservation, unit mismatch rejection and inconsistent ANR/AERA battery snapshots.

Mapping rules:
- AERA `AVAILABLE` / `DEGRADED` proposals with boundaries remain usable, while their status, rationale and limitations are retained.
- `UNCONFIRMED`, `UNAVAILABLE` and `INVALID` proposals do not create a false sufficiency result.
- Fresh direct battery observations map to ANR `MEASURED`; derived/imported/simulated or explicitly unconfirmed values map to `ESTIMATED`.
- Missing, stale, invalid, future-dated or valueless battery signals map to explicit ANR `UNKNOWN`; no zero/full default is introduced.
- AERA boundary energy unit must match the ANR ENERGY metric unit. A battery capacity inconsistent with the boundary capacity, or an ANR current-energy metric inconsistent with the AERA battery snapshot, yields UNKNOWN rather than a false pass.
- The adapter is pure and isolated. It does not modify AERA, choose goals/actions, access World, invoke a Gate, or wire into Living Agent.

Current ANR-2 test inventory: 16 domain-model tests plus 11 AERA adapter tests (27 total). **Execution passed:** the user reported `BUILD SUCCESSFUL` for the combined `AnrNeedModelsTest` and `AeraEnergyNeedAdapterTest` diagnostic run in Termux. Source commits are not, by themselves, a test pass. No APK, device, Living Agent integration or behavioral verification is claimed.

Next gate: run both ANR-2 test classes on Termux. If they pass, continue to deterministic shadow/parity scenarios; if they fail, correct only this isolated ANR package and rerun the affected suites.


## 22. Post-ANR-2 verification and proposal-lifecycle correction

User-reported Termux result for the combined ANR-2 suites:
- `AnrNeedModelsTest`: 16 test methods;
- `AeraEnergyNeedAdapterTest`: 11 test methods;
- Gradle diagnostic compilation and execution: `BUILD SUCCESSFUL`, 27 actionable tasks executed.

A subsequent source review found that the deterministic core did not reject a proposal whose expiry had passed, or a proposal timestamped in the future. This contradicted the declared proposal-lifecycle boundary.

Correction committed on `nexus-anr-stage1-pure-core`:
- `AnrDeterministicCore.kt` now rejects proposals when `createdAtEpochMs > nowEpochMs` or `expiresAtEpochMs <= nowEpochMs`, before admissibility/Pareto output. They produce `INVALID_CANDIDATE` in the no-feasible report.
- `AnrDeterministicCoreTest.kt` adds a regression test covering both expired and future-dated proposals.
- The new lifecycle regression test has **not yet been executed by Gradle/Termux**. The previously passed 15 ANR-1 tests remain valid for their earlier source snapshot; the current ANR-1 suite now contains 16 methods and requires a fresh run.

Current branch head after this correction: `5f6d4a40b01f0ada1203a8cd672cac856e6431ac`.

Next gate: run the current complete ANR-1, ANR-2 and ANR-0 selected suites together. After that, continue with explicit scenario/parity coverage and keep Living Agent integration out of scope until the shadow checks pass. No APK, device, or behavioral verification is claimed.


## 23. Assessment evidence admission hardening

A post-pass review identified that the deterministic core validated evidence referenced by proposals and coupling observations, but did not validate the evidence references embedded in `NeedAssessment` metrics before recording regulation/chronic-shortfall results.

Correction on `nexus-anr-stage1-pure-core`:
- Added `AnrAssessmentDecision` with `ACCEPTED` / `EVIDENCE_INCOMPLETE` and explicit unavailable provenance references.
- The core now requires every non-null current, normative, achievable and target metric reference to resolve to exactly one fresh accepted evidence item before treating that assessment as numerically consumable.
- ESTIMATE/FORECAST events explicitly mark incomplete assessments as not consumed.
- REGULATE events identify when regulation is blocked by incomplete assessment evidence.
- Chronic-shortfall and uncovered-requirement numeric reports now use only accepted assessments; stale/unknown assessment metrics cannot leak into those reports.
- Added regression coverage for stale current-state evidence and UNKNOWN normative evidence; updated the chronic-shortfall positive fixture to provide valid evidence.

The ANR-1 suite now contains 17 test methods. These changes have **not yet been executed by Gradle/Termux**. The previously reported 68-test run applies to the immediately preceding source snapshot, not this hardening revision.

This is evidence-admission hardening, not the full ANR-3 multi-scenario shadow/parity gate. AERA remains unchanged. No Living Agent integration, APK, device, or behavioral verification is claimed.

## 24. ANR-3 model-to-core orchestration bridge — implementation update

Added an isolated AnrNeedModelCycleRunner and four focused JVM tests.

The runner closes the previous ANR-2/ANR-1 connection gap:
- Each NeedAssessment in a cycle must have exactly one matching domain model input; missing, duplicate or mismatched model inputs are rejected rather than silently bypassing specialized evaluation.
- The five evaluators run in stable NeedId order.
- Every model evidence reference must resolve to exactly one fresh, non-UNKNOWN item in the cycle evidence registry. Missing, ambiguous, stale, future-dated or UNKNOWN evidence downgrades that model result's sufficiency and progress to UNKNOWN.
- Specialized sufficiency is copied into NeedAssessment.sufficiency.needModelCheck; specialized progress is copied into the assessment's progress field. The original shared/core sufficiency check is preserved.
- The resulting assessments are passed into AnrDeterministicCore in stable NeedId order during the same cycle.
- The result exposes the model evaluations and exact assessments submitted to the core for audit and testing.

The four new tests cover all-five-model handoff, missing model evidence, stale model evidence and rejection of an assessment without a matching domain input.

Scope remains isolated: no Living Agent wiring, World access, goal/action selection, Gate invocation, active learning, AERA modification or UI change. This is the deterministic model-to-core bridge, not yet the complete ANR-3 scenario/shadow/parity suite.

Verification status: the preceding ANR-0/ANR-1/ANR-2 snapshot passed 69 selected test methods in the user's Termux (BUILD SUCCESSFUL, 3m 40s). The bridge and its four new tests were committed after that run and have not yet been executed by Gradle. Current selected inventory is 73 test methods (25 ANR-0 + 17 ANR-1 + 16 domain models + 11 AERA adapter + 4 bridge); the complete current snapshot therefore requires a fresh Termux run. No APK, device, Living Agent or behavioral verification is claimed.