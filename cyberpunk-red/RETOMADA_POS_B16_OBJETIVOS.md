# Retomada pós-B16 — proteção de objetivos

Escopo: branch audit/cpred-r584-campaign-20261208; não substitui a matriz B16 de 131 itens. Sem nova homologação física.

| Alteração | Evidência | Nível |
|---|---|---|
| Bloqueio de resolução concorrente de evento único e retry após falha | [fa0532ba](https://github.com/bra83/hello-world/commit/fa0532ba74234ed388389569c9d560a72abc7f1e), [29faaedd](https://github.com/bra83/hello-world/commit/29faaedd1414dd61ceda9e0359c909b8f24031bc), [run 48429306135](https://github.com/bra83/hello-world/actions/runs/48429306135) | regressão fonte aprovada 342/342 JS |
| Comandos de objetivo impedem desfecho oposto após restore (Red Chrome Cargo) | [ecd6ef43](https://github.com/bra83/hello-world/commit/ecd6ef43b753155510355ef3150044e94abc90fa), [287516fb](https://github.com/bra83/hello-world/commit/287516fb99b4345b51f906f23d0a00c8f53805e1), [run 48446577072](https://github.com/bra83/hello-world/actions/runs/48446577072) | regressão fonte aprovada 343/343 JS, 341 JVM, 2 atlas; overlays verificados |
| Camada de consequências e intenção IA rejeita desfechos opostos e não emite eventos terminais repetidos | [c4c37a11](https://github.com/bra83/hello-world/commit/c4c37a11ae145f19e0d7a5c23f3fce7fdebe39e5), [b326c830](https://github.com/bra83/hello-world/commit/b326c830dc8902ef439d31609b5912aab762627c), [run 48449189314](https://github.com/bra83/hello-world/actions/runs/48449189314) | código e teste publicados; CI pendente na consulta |

## Pendências
- Consolidar estes resultados na matriz original; caminho da matriz B16 ainda não localizado pelo conector. Não alterar contagem de itens homologados sem evidência.
- Exercitar percursos reais das 18 aventuras, incluindo consequências, recompensas, falhas, bridge e interface; testes focalizados não são partidas completas.
- NET Single Shot: topologias exigem fontes verificadas; não inventar. Completar combate, cyberware, terapia, IP e multiclasse, mestre, diário, atlas, companheiros, dados, áudio e TTS/Gemini, independência RAG e restauração conforme matriz.
- APK/emulador/assinatura compatível/Galaxy A57: não validados nesta rodada. Não recomendar campanha definitiva ainda.
- Publicação via Contents API com SHA de blob verificado; conector não expõe tree SHA na consulta de commit. Sem force push/reset. Revalidar HEAD antes de editar.

## Blocos posteriores — evidência verificada

- [Run 48449266049](https://github.com/bra83/hello-world/actions/runs/48449266049), SHA `8a979868`: 344 JS; camada de consequências/IA aprovada (run anterior cancelado).
- [Run 48449644671](https://github.com/bra83/hello-world/actions/runs/48449644671), SHA `080f6ee1`: 345 JS; nove finais alternativos em quatro módulos.
- [Run 48452388477](https://github.com/bra83/hello-world/actions/runs/48452388477), SHA `03875bee`: 347 JS; 29 eventos revisados de oito módulos incorporados ao overlay.
- [Run 48464452941](https://github.com/bra83/hello-world/actions/runs/48464452941), SHA `08e1bc19`: 350/350 JS, 341 JVM, 2 atlas, overlay e contratos de fluxo aprovados. Relógios Reaping Reaper/Stitch e conclusão Popcorn testados no motor.
- Bloco atual: notificação de dias pelo controlador v2, serialização, marcador persistente, rollback de save rejeitado, overlay Android e teste de integração controlador/motor. CI ainda não executada para este bloco. Rodada de combate ainda precisa de produtor host verificado. Não equivale a homologação APK/física.
- A árvore foi recuperada por Git Data API oficial (`git/ref`, `git/commits`, `git/trees`). A matriz `audit/rules_matrix.csv` localizada tem 83 linhas de dados/registro histórico R581; não confundir com a matriz B16 de 131 requisitos ainda não localizada.

- [Run 48472497690](https://github.com/bra83/hello-world/actions/runs/48472497690): fonte aprovada, overlay falhou por escape incorreto de regex Python. Corrigido em `903c636353aa7e89109e24b23f8a0db80524ecd9`; [run 48498451458](https://github.com/bra83/hello-world/actions/runs/48498451458) aprovou 351/351 JS, 341 JVM, 2 atlas e instalação do controlador de relógios no overlay Android. Não é APK executado.
- Novo bloco: cinco módulos legados receberam condições explícitas de encerramento derivadas das flags de resolução já existentes; o status COMPLETED representa encerramento narrativo, não vitória ou pagamento. Teste de motor e overlay publicados; CI pendente.

- [Run 48498680274](https://github.com/bra83/hello-world/actions/runs/48498680274), SHA `272f307d`: 352/352 JS, 341 JVM, 2 atlas, cinco contratos de encerramento copiados ao overlay Android. Novo bloco testa nove percursos do início ao final por eventos de módulo, reabertura após eventos, adaptador host com recibos simulados (não são rolagens nativas nem UI). Guardas de contrato/filme e proteção de iniciativa COMBAT_READY versus resolução. Ainda faltam provas de combate concluído com produtor nativo/UI e demais percursos; não declarar One Red Night homologada. CI pendente.

- [Run 48580440294](https://github.com/bra83/hello-world/actions/runs/48580440294) falhou 3 de 357 JS: acesso a trigger ausente em fixture antiga e duas assertivas incorretas de marcação ONCE para eventos REPEATABLE. 354 JS passaram; 341 JVM, 2 atlas e overlay aprovados. Correção preserva semântica REPEATABLE, verifica flags e ledger de consequências restauradas; acrescenta três percursos Drummer and the Whale. Total 12 percursos de eventos programados em cinco módulos (recibos host simulados; não equivalem a partidas completas na UI). CI pendente.

- [Run 48580999850](https://github.com/bra83/hello-world/actions/runs/48580999850), SHA `b7ee6e00`: 358/358 JS, 341 JVM, 2 atlas, overlay aprovado; 12 percursos de eventos em cinco módulos. Novo bloco: ordem das seis missões Hope Reborn com pré-requisitos/flags de handoff, impede encerramento prematuro, exige ID para gatilhos PLAYER_* legados e acrescenta sete percursos de Staying Vigilant/Bathed in Red (19 programados em sete módulos, além da sequência de handoffs Hope Reborn). São testes de runtime, não combate/chase real ou integração entre módulos no APK. CI pendente.

- [Run 48586714107](https://github.com/bra83/hello-world/actions/runs/48586714107): 361/361 JS, 341 JVM, 2 atlas, overlay aprovado; 19 percursos de eventos de sete módulos e ordem dos handoffs Hope Reborn. Novo bloco: seleção de missões do modo guiado preserva snapshots das seis missões no mesmo save, exige conclusão e handoff anterior, impede saltos, mantém modo avulso e reverte ledger em falha de save. Teste controlador com fixtures de conclusão, não partidas integrais; CI pendente. Retorno ao módulo spine explicitamente selecionado depois do sexto capítulo consolida o encerramento. UI ainda deve ser testada.

- [Run 48588204959](https://github.com/bra83/hello-world/actions/runs/48588204959), SHA `646cd937`: 362/362 JS, 341 JVM, 2 atlas, overlay aprovado; continuidade guiada de seis missões testada no controlador com fixtures. Novo bloco: objetivo explicitamente condicionado a flag de consequência autoral é reconciliado automaticamente, excluindo propostas AI, com prioridade de falha e idempotência. Angel's Share não encerra por mero acesso ao local final; clímax emite resolução/handoff na mesma operação. Ripping the Ripper passa a emitir o handoff necessário ao controlador sem comando manual. CI pendente; ainda há flags de resolução a comprovar pela interface/regras nativas, e demais lacunas da matriz.

- [Run 48590225790](https://github.com/bra83/hello-world/actions/runs/48590225790), SHA `2259a9d`: 364/364 JS, 341 JVM, 2 atlas, overlay aprovado. Novo bloco: controlador impede conclusão manual fora das condições autorais ou de missão fracassada, valida identidade, reverte legado em falha de save e impede duplicação do registro após reabertura. Fila compartilhada para início/notificação/conclusão manual. Atualiza ADVENTURE_COVERAGE_MATRIX com evidência atual e limites. CI pendente; não afirmar APK atual homologado.
