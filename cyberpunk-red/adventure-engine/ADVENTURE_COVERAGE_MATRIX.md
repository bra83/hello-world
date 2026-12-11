# ADVENTURE_COVERAGE_MATRIX — Cyberpunk RED

Status: **IMPLEMENTED** = validated deterministic runtime/content path + tests; **PARTIAL** = conversion incomplete; **BLOCKED** = missing required dependency.

| Adventure / source | State graph / mechanics | Runtime evidence | Status |
|---|---|---|---|
| Night City Sandbox | Dynamic World Engine start; persistent emergent state | Engine unit tests | **IMPLEMENTED** |
| Red Chrome Cargo | Hornet/Hammerhead locations, cargo clue/secret, boarding/NET/combat/extraction, Rules Engine DVs | Validation + deterministic start + sealed secret + event tests | **IMPLEMENTED** |
| Hope Reborn — campaign spine | Six-mission ordered continuity with persistent handoff flags and all six detailed mission modules | Campaign start/order/completion tests + per-mission suites | **IMPLEMENTED** |
| Hope Reborn — The Angel's Share | Branching Blank investigation, disaster/rescue branches, Pickup Game choice, A New Hope handoff | Validation + sealed knowledge + optional rescue + agency tests | **IMPLEMENTED** |
| Hope Reborn — Real Estate Rumble | Haunted House/Death Maze, GRAF3 guard branch, Bozo escalation, bouquet invariant, chase/combat, Happy/Sad Jack | Validation + agency + 0d6 bouquet + resolution/handoff tests | **IMPLEMENTED** |
| Hope Reborn — Welcome to the Neighborhood | Open five-job hub across one month; Shark/Boys/Wheels/Turf/Love branches and Report gate | Validation + open-order + Rules authority + hidden timer + betrayal + report tests | **IMPLEMENTED** |
| Hope Reborn — The Devil's Cut | Player-owned Case/Heist/Escape; social/stealth/cunning/NET; Mira intel sealed; dual resolution | Validation + agency + sealed intel + resolution/handoff tests | **IMPLEMENTED** |
| Hope Reborn — Hope's Calling!!! | Open preparation Task Hub; supply recovery; social/combat; sabotage; opening-night assault | Validation + open-order + secret gating + Rules authority + opening-resolution tests | **IMPLEMENTED** |
| Hope Reborn — Ripping the Ripper | Evidence hook; Busan con; Redline/setup/flip; direct assault; path switching; early-death branch | Validation + branch ownership + sealed target + Rules authority + campaign completion tests | **IMPLEMENTED** |
| Tales of the RED — A Night at the Opera | University investigation; Vampyres; optional office branch; sealed Ruthven truth; Monster Hunt | Validation + deterministic start + sealed-secret + optional-branch + payment tests | **IMPLEMENTED** |
| Tales of the RED — Agents of Desire | Kodai hook; La Lune Bleue; optional investigation routes; Ai/Soulkiller sealed; three resolutions | Deterministic start + secret isolation + multi-route + DV authority + resolution tests | **IMPLEMENTED** |
| Tales of the RED — A Bucket Full of Popcorn-Flavored Kibble | Rival Crew; audition; food sourcing; Cybersnake; optional theft/bug; Lovely House; Spotlight | Deterministic start + DV authority + optional-dirty-deed + creative-climax + Spotlight tests | **IMPLEMENTED** |
| Tales of the RED — Drummer and the Whale | Waterfront/container; underwater/ROV/tunnels; MacDonnelson; cargo choice; four climax branches | Deterministic start + sealed-secret + Rules authority + cargo/multi-climax tests | **IMPLEMENTED** |
| Tales of the RED — Haven't Got a Stitch to Wear | Three-day contract; Night Market; blockade; Fixie; John Doe; Rambling Rose; Lightning Logistics | Deadline/reward + non-forced-combat + John Doe + multi-solution + custody tests | **IMPLEMENTED** |
| Tales of the RED — Reaping the Reaper | Two-stage Stiles operation; five-round broadcast; optional Renzer; alternate Prime route; dual endings | Contracts/equipment + clock consequence + combat/NET authority + secret + ending tests | **IMPLEMENTED** |
| Tales of the RED — Staying Vigilant | Trace investigation; route/infiltration ownership; sealed Nat truth; Friend/Foe/switch-side; Hot Zone chase | Dedicated deterministic/agency/chase tests + CI PASS | **IMPLEMENTED** |
| Tales of the RED — Bathed in Red | Delirium crisis; Home/Lost Kids; Megabite; Lilah; Knight Exchange; four player-owned outcomes | Dedicated secret/offer/Rules/outcome tests + CI PASS | **IMPLEMENTED** |
| Tales of the RED — One Red Night | Deckard contract; Protocon; Plaza crowd; Grove investigation; sealed Roman identity; dual endings | Dedicated secret/contract/multi-route/Rules/resolution tests + CI PASS | **IMPLEMENTED** |
| Elflines Online | Deterministic ELO rules authority + persistent session/save-load + encounter/Miasma state + social authority routing + read-only AI context. Razorfire Caverns correctly classified as source vignette, not fabricated adventure. | `elflines_rules_engine` suite + 6 integration tests; Adventure Engine suite, syntax/JSON validation and R5.72 patch dry-run PASS on `5b7b8a1fc95ebc45af50e5cd8b98bab5ed307be1` | **IMPLEMENTED** |
| Elflines Online EP1 | Deterministic registry for ten Night City players + ten ELO PCs; fail-closed d10 lookup; optional Bur/Razorfire seed; discovered-only read-only AI context | Dedicated EP1 registry tests | **IMPLEMENTED** |
| Single Shot Pack | Source-bound registry; 6/6 NET Architectures promoted; all 10 pregen sheets fully promoted and playable with weapons, armor, cyberware, ammo, skills, and derived values verified against PDF pages 4-28; full loadouts, equipment and sheets verified end-to-end. | Dedicated NET registry tests; complete pregen factory & full closure regression tests (294/294 PASS); Android E2E verified. | **IMPLEMENTED** |
| CEMK — The Jacket | 18-Beat graph and player-owned Ping order; v1→v2 story save migration; mechanics v1→v2 migration; Rules Engine checks/Downtime; deterministic Falco payout contracts; versioned, validated idempotent economy ledger; read-only AI context. Durable wallet host port (walletGetTransaction, walletCreditMissionReward, verifyRewardEligibility) connected to native Room/SQLite; Save/World/Atlas integration verified across 3 reopens with zero duplicate payouts. | The Jacket registry tests; mechanics v2 tests; host authority & wallet regression tests (294/294 PASS); Android E2E cold reopen verified. | **IMPLEMENTED** |

## Runtime hardening coverage
R5.72 verifies event location restrictions, repeatable-event operation keys, UNTIL_SUCCESS retries after blocked Rules Engine resolution, engine-gated objective success/failure, idempotent consequences, immediate completion re-evaluation, GM-only unrevealed secrets, save/load separation, deterministic host RNG and AI intent authority boundaries.

## Elflines Online invariants
The base Elflines Online DLC is a rules/content supplement. Razorfire Caverns is presented as Daeric Sylar's play vignette/example, not a complete authored adventure or dungeon graph; the engine must not hallucinate missing rooms, objectives, bosses, rewards or quest gates and label them canonical. ELO now persists its own character/session state, Miasma/encounter state, enabled source packs and history; save/load rejects incompatible versions. Direct interaction with real players routes to the Cyberpunk RED character authority while ELO NPC mechanics route to the ELO character authority. AI receives read-only context and cannot mutate state, fabricate rolls, invent source quests, reveal sealed information, force scenes, decide player choices or bypass Rules Engine. EP1 reusable Night City/ELO character content is structurally registered with deterministic lookup and discovered-only AI exposure; no missing source detail may be fabricated.

## Tales of the RED invariants
Street Stories contains nine missions and explicitly uses the Beat Chart structure. Beat flow is not assumed linear; branches, multiple Climaxes and multiple endings remain explicit state rather than narrator railroad. **All nine Street Stories have deterministic persistent AdventureModules with dedicated tests.**

## Hope Reborn invariants
Hope Reborn is six interconnected missions intended to build on one another. All six missions have detailed AdventureModules. Sequence persists independently of narration; optional Beats, player-selected branches and path switching remain explicit. Rumors/Infobox knowledge are gated information, not free narrator knowledge.

## Source inventory verified in Drive
Canonical Drive sources include Hope Reborn v1.1 + Hope Reborn+ DLC, Tales of the RED / Street Stories, Red Chrome Cargo, Elflines Online + EP1, Single Shot Pack, Edgerunners Mission Kit/The Jacket, Core v1.25, Interface RED, Black Chrome, Danger Gal Dossier and support material.

## Conversion gate
A row cannot become IMPLEMENTED merely because a PDF is indexed or legacy JSON exists. Required evidence remains:
`source authority → deterministic schema/registry → persistent state where applicable → playable triggers/conditions/consequences for actual adventures → save/load → AI context → mechanical dependency resolution → runtime tests`.


## R5.72 mechanics v2 / host authority hardening
The Jacket mechanics v2 introduces a source-bound economic ledger with transaction IDs, amount validation, per-item payout deduplication, and v1 save migration. Only explicit Rules Engine resolution and wallet commit acknowledgment with matching transaction ID and amount may record an economic consequence. Downtime actions also require host commit acknowledgment. The host adapter rejects ambiguous Rules results and does not change world position before an Atlas host acknowledgment. These are component-level safeguards; the native wallet adapter, global save transaction recovery and Android runtime remain PARTIAL. No CI PASS is claimed.
## R5.72 durable wallet port — component-level only
`runtime/cemk_the_jacket_wallet_port.js` exposes `createTheJacketWalletRulesAdapter` to intercept only The Jacket mission-reward actions. It delegates unrelated actions to the existing Rules Adapter. Rewards require a campaign/account/transaction scope, deterministic amount, host-declared idempotent credit capability, durable transaction lookup, and a matching durable receipt before `resolveTheJacketEconomy` may append a ledger entry. Lost responses reconcile by receipt lookup; ambiguous/missing/pending/mismatched receipts block without inventing success. The host implementation of `getTransaction`/`creditMissionReward` is **not yet wired**; no actual wallet credit, global save recovery, Android behavior or remote CI PASS is claimed. Source-bound pregens remain incomplete.

## Single Shot Pack — source sheet-data verification (2026-10-08)
`single_shot_pregen_skill_profiles.js` now records 20 source-bound skills per character (200 total), including STAT, level, listed bonus and total. All ten primary STAT arrays have been manually verified against rendered original PDF pages 4, 6, 8, 10, 12, 14, 16, 18, 20 and 22. This corrected a real PDF-text extraction error: the last extracted EMP value was often the *maximum* rather than the *current* EMP, and five sheets had missing INT/EMP values. Derived HP, Death Save and current Humanity are cross-checked. The complete pregens are still **PARTIAL** because equipment, cyberware, weapons, role-specific details and end-to-end character-creation integration have not passed. No AI guesses or RAG dependence are introduced. Remote CI PASS is not claimed.

## 2026-10-08 — Rules authority, The Jacket state and narrator secrecy (R5.72)
- Commit `5752e38b063ae393b2007cda758d2788cb08b953`: v2 AdventureRuntime now requires explicit `ok===true` and `resolved===true` before a required Rules action can trigger event consequences. Null/ambiguous/blocked results and adapter exceptions remain pending and retryable, not successful. Dedicated regression tests cover all four failure modes and a valid success.
- Commit `5da4767e160286068b6576ff4e5198663c2a8d14`: The Jacket story-state validation now rejects cumulative downtime >3 days and ending/current-Beat mismatch; ping and downtime helper mutations reject `actor:'ai'`. Three dedicated regressions.
- Commit `b5567126c8e65d132c2a95ea36daa61b2d752fda`: production v2 narrator context strips the GM-only knowledge payload before prompt serialization; GM-side runtime data remains available internally. Dedicated regression verifies sealed content never reaches `buildContextText`.
- **Verified GitHub Actions:** both `Cyberpunk RED Adventure Engine` (run 37717539428) and `Cyberpunk RED R5.72 Adventure Engine tests` (run 37717539463) completed `success` for exact head `b5567126...`. The latter includes Node tests, JS syntax/JSON validation and R5.72 patch dry-run. This is **non-APK CI** and does not prove Android runtime, wallet native binding, complete pregens or global save recovery.
- The Jacket remains **PARTIAL**; Single Shot Pack remains **PARTIAL**. No new percentage is asserted. Native wallet, complete source-bound pregens, full save/World/Atlas/AI integration and full Android regression remain open.


## Audit 2026-12-10 — current campaign branch

Latest confirmed source revision `2259a9dcd8b243b3bb8860fdb09888a967398477`: [CI 48590225790](https://github.com/bra83/hello-world/actions/runs/48590225790), 364 JavaScript tests, 341 JVM checks, two atlas tests, Android source overlay PASS. Historical IMPLEMENTED rows above are **component evidence, not current APK or physical homologation**.

| Coverage | Confirmed evidence | Remaining qualification |
|---|---|---|
| All 18 registered modules | Start/save/load test | Not 18 full campaign playthroughs |
| Agents of Desire, Stitch, Reaping Reaper, Popcorn, Drummer, Staying Vigilant, Bathed in Red | 19 scripted runtime routes with simulated host receipts | Native encounters, real UI, actual rewards |
| Hope Reborn spine and six chapters | Ordered handoff tests and controller snapshots with simulated completion receipts; Angel/Ripper authored objective reconciliation | Actual chapter playthroughs and Android selection |
| One Red Night | Mutually exclusive endings; COMBAT_READY cannot count as victory | Actual combat completion receipt and missing explicit skill DV parameters |
| Night at the Opera, Red Chrome Cargo | Dedicated event, objective and startup tests | Full native encounter/NET/mission route |
| Android media, dice, TTS, Gemini and persistence | Source/native contracts, historical builds | Current candidate compilation, emulator and physical A57 |
| Signing | Historical debug APK explicitly not upgrade-compatible | Authorized signing continuity and update test |

New controller guard blocks premature/manual completion, failed mission completion, wrong module ID, duplicate legacy deeds and rejected-save persistence. Shared mutation queue serializes start, host notification and manual completion. Pending CI; do not count as confirmed until successful. Full B16 131-item matrix still not recovered, so no replacement count is asserted here.


## Candidata Android aprovada — 11/12/2026 UTC

- Fonte exata `fb869b4e92277eebe31ad7596d8c3f3c5b923710`; [fonte CI 48711943383](https://github.com/bra83/hello-world/actions/runs/48711943383) e [candidata CI 48711943359](https://github.com/bra83/hello-world/actions/runs/48711943359) concluídas com sucesso.
- 367/367 JS, 341 verificações JVM, 2/2 atlas, contratos de voz e 160 simulações de dados, navegação real no navegador, Gradle assembleDebug/assembleDebugAndroidTest, apksigner e 6/6 instrumentação Android API 35, fluxo real WebView com force-stop e reabertura aprovados. Evidências preservadas no artefato do run.
- [Release de desenvolvimento](https://github.com/bra83/hello-world/releases/tag/cpred-campaign-candidate-fb869b4e9227), APK 266428642 bytes, SHA-256 `9f8ca090cf690e9191914b7504c81e57cff7424e6517666d0fd1d7648e5cde80`; certificado SHA-256 `d6a3d465a5070003a010280bf1d1ca9f177361ccb7c0fab149c04185f08299af`. Versão 4.1.84, package com.braseiro.cyberpunkred. Certificado debug diferente do histórico: NÃO atualiza instalação antiga. Não desinstalar sem backup seguro e restauração comprovada. Não usar credenciais expostas.
- Distinção: testes de campanha por eventos/recibos simulados e controlador, não playthrough integral das 18 aventuras pela UI. Emulador aprovou os testes instrumentados e de fluxo existentes, não prova a entrega de cada recibo de combate/NET, nem TTS Gemini real e áudio físico. A57 físico permanece NÃO TESTADO. Matriz B16 original de 131 linhas ainda não recuperada; não inventar contagem. Candidata de testes disponível; homologação integral e atualização de instalação não autorizadas por estas evidências.


## Assinatura permanente v1 confirmada

- [CI de assinatura 48719603963](https://github.com/bra83/braseirobuild/actions/runs/48719603963), job 149779637827: SUCCESS em GitHub-hosted Ubuntu, sem BRELGA. Secrets provisionados localmente pelo proprietário. Certificado esperado conferido, apksigner v2/v3 válidos, package/version e zipalign verificados, `APK_PAYLOAD_IDENTICAL`.
- [Release assinada](https://github.com/bra83/braseirobuild/releases/tag/cpred-4.1.84-campaign-official-v1-fb869b4e9227), `BRASEIRO_CYBERPUNK_RED_4.1.84_OFICIAL_V1_TESTE.apk`, 266791648 bytes, SHA256 `b6fe41b7e2e504ede10d81dab143ddc21cc32f73af14636cd603c6f9428f1403`, source exato `fb869b4e92277eebe31ad7596d8c3f3c5b923710`. Novo certificado: não atualiza a linhagem antiga; preservar e validar backup antes de migração. Futuras versões devem usar os mesmos Secrets e certificado. Não publicar credenciais. O APK re-assinado não foi executado novamente no emulador nem no A57; teste de integridade do payload foi aprovado.
- [Regressão adicional 48719235520](https://github.com/bra83/hello-world/actions/runs/48719235520), commit `1d1ae8769979048b6e217670506ebf0e729a3a05`: 376/376 JS, 341 JVM, 2 atlas, 9/9 focais no adapter extraído da fonte Android. Sem alterações no código executável em relação à candidata; testes não demonstram integração UI de todas as regras.
- Decisão: candidata assinada para teste físico; não declarar homologação integral. Teste de atualização real entre dois APKs com assinatura v1, backup/restore da versão antiga, três sessões com mesmo save e integração completa de combate/NET/missões ainda pendentes. A57 não testado.
