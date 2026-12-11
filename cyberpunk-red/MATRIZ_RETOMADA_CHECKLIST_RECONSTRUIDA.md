# Matriz de retomada reconstruída — Cyberpunk RED 4.1.84

Base: Checklist_Cyberpunk_RED(1).md, 122 linhas, fornecido pelo usuário. **Reconstrução de evidências por grupos de requisito**, não a matriz B16 original de 131 itens (não localizada). Não representa inventário exaustivo por regra, variante, página ou equipamento. Preserva audit/rules_matrix.csv histórico sem alteração. Nenhuma aprovação de integração foi inferida apenas a partir de testes isolados.

Candidata exata `fb869b4e92277eebe31ad7596d8c3f3c5b923710`: [CI fonte](https://github.com/bra83/hello-world/actions/runs/48711943383), [CI Android e logs](https://github.com/bra83/hello-world/actions/runs/48711943359), [APK publicado](https://github.com/bra83/hello-world/releases/tag/cpred-campaign-candidate-fb869b4e9227). Fonte/logic e integração Android separados. Todas as linhas A57 = NÃO TESTADO. Resultados observados abaixo são nomes de testes e síntese de logs, não nova execução. Onde fonte/página individual não foi recuperada, consultar referência histórica R581 e fonte adotada; não atribuir páginas por suposição. Assinatura nova [run 48714291570](https://github.com/bra83/braseirobuild/actions/runs/48714291570) ainda não confirmada.

| Área | Grupos | Passou (escopo lógico indicado) | Parcial | Não testado | Bloqueado |
|---|---:|---:|---:|---:|---:|
| Dados | 3 | 1 | 2 | 0 | 0 |
| Fichas | 3 | 1 | 2 | 0 | 0 |
| Combate | 12 | 0 | 11 | 1 | 0 |
| Roles | 10 | 0 | 10 | 0 | 0 |
| NET | 11 | 0 | 11 | 0 | 0 |
| Sistemas | 7 | 0 | 7 | 0 | 0 |
| Aventuras | 18 | 0 | 18 | 0 | 0 |
| Suplementos | 18 | 0 | 12 | 6 | 0 |
| Mundo | 2 | 0 | 2 | 0 | 0 |
| Motor | 3 | 0 | 3 | 0 | 0 |
| Android | 6 | 1 | 4 | 0 | 1 |
| Ensaio | 4 | 0 | 0 | 4 | 0 |

## Evidência por grupo

| ID | Área | Regra/escopo | Esperado | Observado (CI acima) | Motor/componente | Android | A57 |
|---|---|---|---|---|---|---|---|
| REC-001 | Dados | DV e empate | Total > DV; defensor vence empate | DV 14/15/16 contra 15 e empate defensor: casos focais confirmados; outros modificadores e UI pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-002 | Dados | Críticos naturais e Sorte | Um dado adicional; Sorte antes do teste; reposição | 1 e 10 naturais, dado complementar único: 9/9 focais; Sorte e demais variantes pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-003 | Dados | Dados físicos | Face, total, replay sem duplicação | ContractTest: 160 simulações, top-face e replay; instrumentação MediaDiceSpeechTest | PASSOU | PARCIAL | NÃO TESTADO |
| REC-004 | Fichas | Streetrat, Edgerunner e Complete Package | Três métodos e limites; derivados e Lifepath | Criação e navegação verificadas em characters.cjs; não três métodos integralmente | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-005 | Fichas | PC, aliado e NPC: importação/identidade | Preservar ID, vínculos, retrato e equipamentos | Importação de aventura e navegação de personagens; identidade de cada tipo não comprovada | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-006 | Fichas | IP e multiclasse | Custos e saldo, Rank 4, save | IP exact cost, cap and immutability; multiclass acquisition preserves previous state and costs 60 IP; campaign export survives skill advancement; JVM 11 ledger | PASSOU | NÃO TESTADO | NÃO TESTADO |
| REC-007 | Combate | Iniciativa e economia de ações | Ordem, desempate, movimento, ação e retomada | R581 histórica R03-01/02; recibo de rodada Reaping Reaper simulado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-008 | Combate | Distância, alcance e Evasão | DV muda com distância real e Evasão permitida | Faixas exatas de pistola e limites confirmados no adapter montado; Evasão e distância real na UI pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-009 | Combate | ROF, munição, recarga e acessórios | Gasto de munição e ações por ataque | ROF: gasto ao errar, limite de munição, recusa vazio e SP sequencial; recarga/acessórios/UI pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-010 | Combate | Tiro mirado | Cabeça 14 vs SP11: 6 PV; SP10; corpo intacto | Dano 14 contra SP11 cabeça: -6 PV/SP10; penalidade de mira, perna, item e SP corporal separado pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-011 | Combate | Autofire e supressão | Multiplicador, margem, munição, resistência e cobertura | Autofire: DV, margem, cap, 10 munições, SP; supressão com cobertura, distância, linha de visão e empate; UI pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-012 | Combate | Explosão e cobertura | Dois alvos, exclusão de alvo fora de área, cobertura e críticos | Cobertura destrutível e explosão sobre alvos fornecidos: testes aprovados; seleção real de área e críticos individuais pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-013 | Combate | Briga, armas brancas e artes marciais | Agarrar, escapar, estrangular, arremessar, quatro artes | Empate defensor; arma branca reduz SP ímpar arredondado para cima, briga usa SP cheio; demais manobras pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-014 | Combate | SP e ablação | SP11 vs dano11: intacto; dano14: -3 PV/SP10 | SP11 vs dano11 intacto; dano14 -3 PV/SP10; crítico absorvido: -5 PV sem ablação; variantes pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-015 | Combate | Ferimento crítico | Dois ou mais seis, efeitos e dano direto | Zero, um, dois e três resultados 6; bônus direto mesmo absorvido; efeito persistente/região/exceções pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-016 | Combate | Ferido/morte | Limites, death save e estabilização | Limites PV, empate em death save e penalidade acumulada testados; estabilização e retomada real pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-017 | Combate | Perigos e drogas | Duração, danos, efeitos e relógio | World Clock: rest healing; efeitos específicos não comprovados por sessão | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-018 | Combate | Inimigos reais | Ficha, rendição, fuga, morte, tokens e diário | Sem encontro completo na UI documentado | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-019 | Roles | Rockerboy | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-020 | Roles | Solo | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-021 | Roles | Netrunner | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-022 | Roles | Tech | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-023 | Roles | Medtech | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-024 | Roles | Media | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-025 | Roles | Exec | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-026 | Roles | Lawman | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-027 | Roles | Fixer | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-028 | Roles | Nomad | Rank, habilidade, limites, consequência persistente | all ten role upgrades; all ten roles initialize valid rank 1-10 allocations; 322 verificações JVM de Role; prova individual em mesa não concluída | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-029 | NET | Jack-in / ações físicas | Alcance, equipamento, escolha ação física/NET | Netrunning: Actions per Turn; NET budget only accepts valid ranks; alcance e iniciativa combinada pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-030 | NET | Habilidades Interface | Scanner, Backdoor, Cloak, Control, Eye-Dee, Pathfinder, Slide, Virus, Zap | Interface Checks; Virus rejects invalid drafts; Slide penalty; conjunto de habilidades em percurso pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-031 | NET | ICE e programas | ICE antipessoal/antiprograma, REZ, deck e iniciativa | ICE effects respect Shield and Armor; multiple ICE; ICE cannot attack twice; boosters; atacante requer alvo | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-032 | NET | Controle/Demon e jack-out | Dispositivo físico, Demon, desconexão e reconexão | Safe vs Unsafe Jack Out; unsafe jackout detects active floor ICE; dispositivo e Demon pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-033 | NET | Retomada NET | Andar, ICE, programas e ações após reabrir | Virus resumes after JSON reload; persistência de turnos; JVM NET 8 checks; UI pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-034 | NET | Single Shot arquitetura 1 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-035 | NET | Single Shot arquitetura 2 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-036 | NET | Single Shot arquitetura 3 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-037 | NET | Single Shot arquitetura 4 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-038 | NET | Single Shot arquitetura 5 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-039 | NET | Single Shot arquitetura 6 | Percorrer arquitetura individual e resolver no mapa | 6 Single Shot Pack NET Architectures validation e load; percurso individual não documentado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-040 | Sistemas | Cyberware instalação/removal | Slots, fundações, fundos, pares e incompatibilidade | Cyberware: Surgery requirements and Humanity Loss; demais casos não individualizados | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-041 | Sistemas | Humanidade e terapia | Perda/máximo, EMP, ciberpsicose, terapia | Humanity penalties omit uninstalled and medical items; Negative Humanity changes control; terapia não comprovada | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-042 | Sistemas | Medicina e recuperação | Estabilização, cirurgia, drogas e Trauma Team | Death Save resolution; World Clock: Rest healing per full day crossed; demais casos pendentes | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-043 | Sistemas | Economia | Compra/venda/estoque/débito | Negative: purchase insufficient funds; sale missing item; 8 Price Categories; carteira The Jacket idempotente; inventário geral pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-044 | Sistemas | Downtime | Hustle, aluguel, estilo, terapia, Tech | The Jacket downtime one action/day; receipt and save; demais sistemas não exercitados | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-045 | Sistemas | Veículos | Condução, perseguição, colisão, SDP e posição | Staying Vigilant percorre ramo com chase simulado; combate veicular real não comprovado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-046 | Sistemas | Social e investigação | Teste oposto, Facedown, reputação, pistas | Empate defensor; descoberta persistente; Agents of Desire DV17/DV24 e recibos simulados; Facedown não comprovado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-047 | Aventuras | Night City Sandbox | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Início/restauração sem RAG; início em mundo dinâmico | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-048 | Aventuras | Red Chrome Cargo | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Validação, início, segredo selado, objetivo e proteção contra reversão | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-049 | Aventuras | Hope Reborn (estrutura) | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Sequência de seis handoffs e snapshots de controlador; fixtures de conclusão | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-050 | Aventuras | The Angel's Share | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Ramos opcionais e resolução condicionada ao clímax; flags de teste | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-051 | Aventuras | Real Estate Rumble | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | GRAF3 opcional, bouquet sem dano, resolução e 500eb em inventário simulado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-052 | Aventuras | Welcome to the Neighborhood | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Cinco trabalhos e gate de relatório; testes focais, não percurso completo | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-053 | Aventuras | The Devil's Cut | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Heist com finais vazio/cheio e pagamento condicionado; testes focais | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-054 | Aventuras | Hope's Calling | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Task hub e resolução; testes focais | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-055 | Aventuras | Ripping the Ripper | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Dois finais exclusivos e handoff automático; flags de teste | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-056 | Aventuras | A Night at the Opera | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Início, segredo, escolha opcional e conclusão condicionada; testes focais | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-057 | Aventuras | Agents of Desire | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 3 percursos com falha/retry, escolhas e reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-058 | Aventuras | Popcorn-Flavored Kibble | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 2 percursos com/sem trabalho opcional e reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-059 | Aventuras | Drummer and the Whale | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 3 percursos (carga, sem carga, tomada) e reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-060 | Aventuras | A Stitch to Wear | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 2 percursos, prazo, escolhas e reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-061 | Aventuras | Reaping the Reaper | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 2 percursos, relógio 5 rodadas e recibos simulados; produtor UI não provado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-062 | Aventuras | Staying Vigilant | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 3 percursos amigo/inimigo/mudança de lado com reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-063 | Aventuras | Bathed in Red | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | 4 percursos da troca, finais e reload | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-064 | Aventuras | One Red Night | Abertura, escolhas, mecânica real, consequências, recompensas e reabertura | Finais exclusivos; COMBAT_READY não conta como vitória; combate real pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-065 | Suplementos | The Jacket | 18 beats; pagamento idempotente e três reaberturas | The Jacket registry full beat topology; durable wallet; lost network response; strict readback; história completa na UI pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-066 | Suplementos | Single Shot ficha 1 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-067 | Suplementos | Single Shot ficha 2 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-068 | Suplementos | Single Shot ficha 3 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-069 | Suplementos | Single Shot ficha 4 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-070 | Suplementos | Single Shot ficha 5 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-071 | Suplementos | Single Shot ficha 6 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-072 | Suplementos | Single Shot ficha 7 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-073 | Suplementos | Single Shot ficha 8 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-074 | Suplementos | Single Shot ficha 9 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-075 | Suplementos | Single Shot ficha 10 | Abrir seletor, equipar, habilidade, reabrir | All 10 Single Shot Pack characters convert to complete web-playable sheets; uso individual no Android não demonstrado | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-076 | Suplementos | Elflines Online/EP1 | Entrada/saída, avatar separado, regras e persistência | session round-trips; Miasma; social authority; Razorfire vignette; EP1 10+10; UI pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-077 | Suplementos | Black Chrome | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-078 | Suplementos | Interface RED | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-079 | Suplementos | Danger Gal Dossier | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-080 | Suplementos | Data Pack | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-081 | Suplementos | Toggle's Temple | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-082 | Suplementos | Edgerunners vs 2045 | Inventariar e testar efeitos próprios e isolamento | Sem evidência atual exaustiva por item/opção; não certificar por índice | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-083 | Mundo | Sandbox, solo, oficial e importação JSON | Prévia, confirmação, cancelamento, reimportação, legado | 18 módulos start/recover; importação braseiro.adventure/v1; conclusão manual, legado e rollback; todos caminhos UI pendentes | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-084 | Mundo | Atlas e Mundo Vivo | Viagem POIs, tempo, cena, NPC, clima e rollback | Atlas 2/2; atomic start/Atlas receipt mismatch; browser navigation; NPC agenda não comprovada | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-085 | Motor | Ações registradas e resolvedores | Chamador UI/host; recibos incompletos, tardios e outra campanha | Fail-closed adapters e The Jacket host scopes; cruzamento de todas ações pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-086 | Motor | RAG/offline | Mecânicas e aventuras sem PDF e rede | runtime progresses without RAG PDF or network services; prova integrada offline pendente | PARCIAL | NÃO TESTADO | NÃO TESTADO |
| REC-087 | Motor | Mestre, escolhas e três modos aliados | Narrativa usa resultado real; somente ação confirmada altera estado | Opening/choices/engine publication PASS; companion modes não comprovados | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-088 | Android | Layout teclado e Voltar | Controles acessíveis em A57 | Browser 360/412/768; WebView navigation/menu; A57 não disponível | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-089 | Android | Imagens de cena e retrato | Importação, associação, cancelamento, Gemini e restauração | MediaDiceSpeechTest 6/6; fluxo de mídia; geração real e associação em todos caminhos pendentes | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-090 | Android | TTS e streaming | Kokoro e Gemini, velocidade, voz, latência, interrupção | Speech REST 3.8 request; profile outside transcript; chunks/offsets; voz física e streaming real não verificados | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-091 | Android | Force-stop e save | Movimento, turno, compra, recompensa, três reaberturas, backup | Android flow force-stop and reopen; contratos SQLite; backup/restore e todas mutações pendentes | PARCIAL | PARCIAL | NÃO TESTADO |
| REC-092 | Android | APK candidato | Gradle, certificado e SHA-256 | BUILD SUCCESSFUL; APK publicado 266428642 bytes; SHA 9f8ca090…; 6/6 instrumentação | PASSOU | PASSOU | NÃO TESTADO |
| REC-093 | Android | Atualização por cima | Mesma linhagem, save preservado | Assinatura permanente v1 publicada; incompatível com certificado antigo; backup/migração e atualização entre duas builds v1 pendentes | BLOQUEADO | BLOQUEADO | NÃO TESTADO |
| REC-094 | Ensaio | Sessão 1 — contrato | Contrato, compra, viagem, NPC, pista e reabertura | Não há prova de três sessões integradas com o mesmo save no emulador ou A57 | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-095 | Ensaio | Sessão 2 — operação | Combate físico/NET, cobertura, munição, ferimento e interrupção no turno | Não há prova de três sessões integradas com o mesmo save no emulador ou A57 | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-096 | Ensaio | Sessão 3 — consequências | Tratamento, prêmio, IP, próxima aventura, replay e backup | Não há prova de três sessões integradas com o mesmo save no emulador ou A57 | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |
| REC-097 | Ensaio | Controle — ramo de falha | Comparar prêmio, objetivo e consequência após abandono | Não há prova de três sessões integradas com o mesmo save no emulador ou A57 | NÃO TESTADO | NÃO TESTADO | NÃO TESTADO |

## Decisão de liberação

Candidata para teste físico. Não afirmar campanha homologada. A prioridade é provar ensaio de três sessões, assinatura/upgrade e integração de combate/NET/diário/recompensa. Não desinstalar a versão antiga sem backup restaurável verificado. A lista acima não resolve a exigência de matriz exaustiva: subdividir os grupos e recuperar as fontes/páginas e casos por regra em auditoria posterior.


## Assinatura permanente v1 confirmada

- [CI de assinatura 48719603963](https://github.com/bra83/braseirobuild/actions/runs/48719603963), job 149779637827: SUCCESS em GitHub-hosted Ubuntu, sem BRELGA. Secrets provisionados localmente pelo proprietário. Certificado esperado conferido, apksigner v2/v3 válidos, package/version e zipalign verificados, `APK_PAYLOAD_IDENTICAL`.
- [Release assinada](https://github.com/bra83/braseirobuild/releases/tag/cpred-4.1.84-campaign-official-v1-fb869b4e9227), `BRASEIRO_CYBERPUNK_RED_4.1.84_OFICIAL_V1_TESTE.apk`, 266791648 bytes, SHA256 `b6fe41b7e2e504ede10d81dab143ddc21cc32f73af14636cd603c6f9428f1403`, source exato `fb869b4e92277eebe31ad7596d8c3f3c5b923710`. Novo certificado: não atualiza a linhagem antiga; preservar e validar backup antes de migração. Futuras versões devem usar os mesmos Secrets e certificado. Não publicar credenciais. O APK re-assinado não foi executado novamente no emulador nem no A57; teste de integridade do payload foi aprovado.
- [Regressão adicional 48719235520](https://github.com/bra83/hello-world/actions/runs/48719235520), commit `1d1ae8769979048b6e217670506ebf0e729a3a05`: 376/376 JS, 341 JVM, 2 atlas, 9/9 focais no adapter extraído da fonte Android. Sem alterações no código executável em relação à candidata; testes não demonstram integração UI de todas as regras.
- Decisão: candidata assinada para teste físico; não declarar homologação integral. Teste de atualização real entre dois APKs com assinatura v1, backup/restore da versão antiga, três sessões com mesmo save e integração completa de combate/NET/missões ainda pendentes. A57 não testado.
