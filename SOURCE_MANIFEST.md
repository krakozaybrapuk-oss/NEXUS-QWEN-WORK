# Source manifest — NEXUS EA-3a / DN-SG audit

- Source repository: https://github.com/krakozaybrapuk-oss/NEXUS
- Source branch: `nexus-dn-sg-first-loop`
- Exact immutable source commit: `8cdd002ba9aa4a796093a7a1f0d544b302a7c2e3`
- Audit workspace branch: `audit/ea3a-current`
- Source files are preserved verbatim in `SOURCE_BUNDLE_PART_1.md`, `SOURCE_BUNDLE_PART_2.md`, and `SOURCE_BUNDLE_PART_3.md`.
- Integrity identifiers are GitHub Git blob SHA-1 values, not SHA-256 file hashes.
- 42 unique source/test/document files imported across five source bundles (one supporting bundle repeats WorldObservation.kt as context). All were fetched from the same exact source commit.

| Source file | Git blob SHA-1 |
|---|---|
| app/src/main/java/org/nexus/developmental/world/WorldInteractionPhysics.kt | 3621aee2341b6f04fa6e166dbfa628e40d44f2eb |
| app/src/main/java/org/nexus/developmental/world/WorldMapConfiguration.kt | 1550652acdceabf6c9868e3b0bf81429821de23b |
| app/src/main/java/org/nexus/developmental/world/WorldObjectPresetCatalog.kt | a5005de8c1c2406dc274b8da43469bf7944cd1e1 |
| app/src/main/java/org/nexus/developmental/world/WorldObjectProperties.kt | a02f66f8ab79cede495632292f62a7ac3b08e4d9 |
| app/src/main/java/org/nexus/developmental/agent/ContactTemperatureSensor.kt | 8a8f0f7082484d1f8b2b0b077dae99e947a4194b |
| app/src/main/java/org/nexus/developmental/simulation/DevelopmentalSimulation.kt | 6364c7f66a2e2077c92ed5802ec70323be3a250a |
| app/src/test/java/org/nexus/developmental/simulation/DevelopmentalSimulationTest.kt | 48ff46c42671de5fc376e32062a89f89c741f818 |
| app/src/main/java/org/nexus/cognitive/DevelopmentalExperimentController.kt | 0719c325ac7d97fb2d9edeb7bc3b3ad72ed88ef3 |
| app/src/main/java/org/nexus/developmental/agent/DevelopmentalAgent.kt | 16913a52af5f1f4eda401327d98deec1c2c4d4dd |
| app/src/main/java/org/nexus/developmental/agent/AgentMemory.kt | 038aba06bc5609ac59c51fc66b100e7320030700 |
| app/src/main/java/org/nexus/developmental/agent/AdaptiveActionPlanner.kt | 1705ffdd3d4e538eaee338323afa31869af82ff6 |
| app/src/main/java/org/nexus/developmental/agent/SurvivalHomeostasis.kt | d5a1cc6476238e645359ad168c48c85a6ec22019 |
| app/src/main/java/org/nexus/developmental/agent/WorldObservation.kt | e3910f9173acd024490e46da9ecb58571c2264f0 |
| app/src/main/java/org/nexus/developmental/world/DevelopmentalWorld.kt | f80498ade213188ad0346030a47d6cfe4d517c89 |
| app/src/main/java/org/nexus/contracts/CanonicalDigest.kt | 9f67aef19364beaecd5e9addb2bc9cc237ce1358 |
| app/src/main/java/org/nexus/decision/DecisionContracts.kt | d61de19591c5751d8c1fe58bdd5937348fad9c58 |
| app/src/main/java/org/nexus/decision/AgentCandidateGenerator.kt | c2012474f9d17f342301170e00ebba153c59ac85 |
| app/src/main/java/org/nexus/decision/DecisionNexusArbitrator.kt | 44c849a4e22d4eaf4adb31e82b2bc2ae5ca88eff |
| app/src/main/java/org/nexus/safety/SafetyGateContracts.kt | c1a51d48241b346b0252900345503376f60db10a |
| app/src/main/java/org/nexus/safety/SafetyGateEvaluator.kt | ead45702ff96c1902b6cdcfed170f20b37bdf45b |
| app/src/main/java/org/nexus/safety/DevelopmentalWorldSafetyEvidenceProvider.kt | c912387ab2b816185b2f15ad91b82bcd57802646 |
| app/src/main/java/org/nexus/execution/AgentActionOutcome.kt | 56d10e7c1c6613e5730c8fd780b5a91b47a87f5e |
| app/src/main/java/org/nexus/developmental/evolution/AgentObservationMemoryUpdater.kt | 48748db4a1fdd4a415e2c13997b3fa7498ef5687 |
| app/src/main/java/org/nexus/developmental/evolution/DevelopmentalAgentProposalBridge.kt | eced478f1ec5c0d6f812ec674589d6f0025a0223 |
| app/src/main/java/org/nexus/developmental/evolution/DecisionNexusGoalCommitBridge.kt | c6703012a900d229fcbc4a12b73af82eea397fe5 |
| app/src/main/java/org/nexus/developmental/evolution/AgentOutcomeMemoryRecorder.kt | e691e94620a75eeeb6bfe9694412861a3847a3af |
| app/src/main/java/org/nexus/developmental/evolution/WorldActionCanonicalizer.kt | 00458b8ce6419d8078c46d7d60820e17cddee8ff |
| app/src/main/java/org/nexus/developmental/evolution/SafetyAuthorizedWorldExecutor.kt | fc4606fba28111d4344439e380e695c93b2d8c90 |
| app/src/test/java/org/nexus/developmental/agent/DevelopmentalAgentTest.kt | 718fb6c0c0339f3910ac2e95525b287d2fdbbdce |
| app/src/test/java/org/nexus/decision/DecisionContractsTest.kt | c6862d3337757e9e4dcbfa811b3a847008169ba2 |
| app/src/test/java/org/nexus/decision/AgentCandidateGeneratorTest.kt | 78e09beb2511de2d7eb82dec0d982af4f3828eb9 |
| app/src/test/java/org/nexus/decision/DecisionNexusArbitratorTest.kt | 6bf8a4f3bf7046762de6e343fb38f123bc0c7a24 |
| app/src/test/java/org/nexus/developmental/evolution/DevelopmentalAgentProposalBridgeTest.kt | d69e8607301f3e16c913043196cf0e2e6f60bebc |
| app/src/test/java/org/nexus/developmental/evolution/DecisionNexusGoalCommitBridgeTest.kt | 2a6c69fbf4221bc04c20982c708cc2657facc1b7 |
| app/src/test/java/org/nexus/developmental/evolution/AgentOutcomeMemoryRecorderTest.kt | d4e44bff7d5d6be41d9ffad9a5b2565f537b9919 |
| app/src/test/java/org/nexus/developmental/evolution/WorldActionCanonicalizerTest.kt | 77fc65b3a0b5225725c9e121b462eae40808f2b3 |
| app/src/test/java/org/nexus/developmental/evolution/SafetyAuthorizedWorldExecutorTest.kt | 763719cd708fd107d7dc823c2d9185aa049e563d |
| app/src/test/java/org/nexus/safety/SafetyGateContractsTest.kt | 3a7b67904f86e47bed65d5b23de1150a0348e453 |
| app/src/test/java/org/nexus/safety/SafetyGateEvaluatorTest.kt | 5de5113acdf6619ff0657bccbee2a6586061fe29 |
| app/src/test/java/org/nexus/safety/DevelopmentalWorldSafetyEvidenceProviderTest.kt | 02afb6779a3160daf86a2d45de3f03c4f8f22f67 |
| docs/NEXUS_DN_SG_FIRST_LOOP_STATUS.md | 8811a90d2280572def5385ea24875f888a89b915 |
| docs/NEXUS_EA2_STATE_PRESERVING_ADAPTER_DESIGN_v0_1.md | 59487add39fcbf9d484f88b36d3ccad0d40826b9 |
