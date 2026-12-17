"""Overlay for:
1. Single Shot Pack NET graph navigation & selector (netrun.js + index.html)
2. Official Medtech Humanity Therapy + Living World + Dice Engine (sheets.js + index.html)
3. Per-Member Ally Control Modes (EU / MESTRE / MESTRE COM CURADORIA) + Proposal Queue (sheets.js + index.html)
"""
from pathlib import Path


def apply_ui_therapy_and_companions(app: Path) -> None:
    index_html = app / 'index.html'
    if index_html.exists():
        html = index_html.read_text(encoding='utf-8')

        cyber_anchor = '<div class="panel"><div class="panel-title"><span>CYBERWARE</span><span>HUMANIDADE</span></div><div class="sheet-skills" id="sheetCyberware"></div></div>'
        cyber_replacement = (
            cyber_anchor
            + '\n<div class="panel"><div class="panel-title"><span>TERAPIA • HUMANIDADE &amp; DEPENDÊNCIAS</span><span>CORE p.229</span></div><div class="therapy-panel" id="sheetTherapyBox"></div></div>'
        )
        if cyber_anchor in html and 'id="sheetTherapyBox"' not in html:
            html = html.replace(cyber_anchor, cyber_replacement, 1)

        npc_anchor = '<div class="scene-npc-strip" id="sceneNpcList"><div class="empty-inline">Nenhuma presença confirmada nesta cena.</div></div>'
        npc_replacement = (
            npc_anchor
            + '\n<div class="ally-mode-bar"><label>MODO PADRÃO DE ALIADOS<select id="allyControlMode" aria-label="Controle de aliados">'
            + '<option value="MESTRE">MESTRE</option>'
            + '<option value="EU">EU</option>'
            + '<option value="MESTRE COM CURADORIA">MESTRE COM CURADORIA</option>'
            + '</select></label><small class="rule-note" id="allyControlModeHint">Mestre controla aliados autonomamente.</small></div>'
            + '<div class="ally-members-list" id="allyMembersList"></div>'
            + '<div class="ally-curation-bar hidden" id="allyCurationBar">'
            + '<input id="allyCurationInput" maxlength="220" placeholder="Use as propostas individuais abaixo"/>'
            + '<button class="primary" id="allyCurationSendBtn" type="button">APROVAR / ENVIAR</button></div>'
        )
        if npc_anchor in html and 'id="allyMembersList"' not in html:
            html = html.replace(npc_anchor, npc_replacement, 1)

        net_anchor = '<div class="panel"><div class="panel-title"><span>ARQUITETURA NET</span><span>andares</span></div><div class="net-architecture" id="netArchitecture"></div></div>'
        net_replacement = (
            '<div class="panel"><div class="panel-title"><span>SINGLE SHOT PACK • ARQUITETURAS NET</span><span>6 OFICIAIS</span></div>'
            + '<div class="action-row"><select id="netSingleShotSelect" aria-label="Arquitetura Single Shot Pack"></select>'
            + '<button class="primary" id="netSingleShotActivateBtn" type="button">CARREGAR ARQUITETURA</button></div></div>\n'
            + net_anchor
        )
        if net_anchor in html and 'id="netSingleShotSelect"' not in html:
            html = html.replace(net_anchor, net_replacement, 1)

        index_html.write_text(html, encoding='utf-8')
        print('Patched web/app/index.html with Therapy panel, Per-Member Ally Control, and Single Shot NET selector')

    netrun_js = app / 'netrun.js'
    if netrun_js.exists():
        njs = netrun_js.read_text(encoding='utf-8')
        imp_old = "import {generateArchitecture,netActionsForInterface,startNetTurn,spendNetAction,pathfinder,backdoor,eyeDee,controlNode,zapCurrent,scanner,slideCurrent,installVirus,advanceFloor,interfaceCheck,NETRUN_RULE_SOURCE,NET_PROGRAMS,BLACK_ICE,encounterCurrentBlackIce,resolveCurrentBlackIceTurn,importSourceArchitecture,setSourceArchitectureFloor,markCurrentBlackIceStealthBypassed,clearBlackIceStealthBypass} from '../adapter/cpred_netrun.js';"
        imp_new = (
            "import {generateArchitecture,netActionsForInterface,startNetTurn,spendNetAction,pathfinder,backdoor,eyeDee,controlNode,zapCurrent,scanner,slideCurrent,installVirus,advanceFloor,connectedFloorIndices,moveToFloor,interfaceCheck,NETRUN_RULE_SOURCE,NET_PROGRAMS,BLACK_ICE,encounterCurrentBlackIce,resolveCurrentBlackIceTurn,importSourceArchitecture,setSourceArchitectureFloor,markCurrentBlackIceStealthBypassed,clearBlackIceStealthBypass} from '../adapter/cpred_netrun.js';\n"
            + "import {SINGLE_SHOT_NET_ARCHITECTURES} from './single_shot_pregen_factory.js';"
        )
        if imp_old in njs and 'SINGLE_SHOT_NET_ARCHITECTURES' not in njs:
            njs = njs.replace(imp_old, imp_new, 1)

        bind_old = "const six=$('#netSixgunBoost');if(six)six.onclick=()=>this.sixgunExtraAction();"
        bind_new = (
            bind_old
            + "const sspSel=$('#netSingleShotSelect'),sspBtn=$('#netSingleShotActivateBtn');"
            + "if(sspSel){sspSel.innerHTML=Object.entries(SINGLE_SHOT_NET_ARCHITECTURES).map(([key,a])=>`<option value=\"${esc(key)}\">${esc(a.name)} (${a.floors.length} andares • ${esc(a.sourcePage||'')})</option>`).join('');}"
            + "if(sspBtn)sspBtn.onclick=()=>{const id=$('#netSingleShotSelect')?.value,arch=SINGLE_SHOT_NET_ARCHITECTURES[id];if(arch&&this.activateSourceArchitecture({source:'single_shot_pack',architecture:arch,nodeIndex:0})){this.toast(`Arquitetura ${arch.name} carregada.`);}};"
        )
        if bind_old in njs and 'netSingleShotSelect' not in njs:
            njs = njs.replace(bind_old, bind_new, 1)

        render_old = "$('#netArchitecture').innerHTML=s.floors.map((f,i)=>{const visible=f.revealed||i<=s.currentFloor;return `<div class=\"net-floor ${i===s.currentFloor?'current':''} ${visible?'':'hidden-floor'}\"><span>${i+1}</span><div><b>${visible?esc(f.label):'???'}</b><small>${visible?(f.dv?'DV '+f.dv:'')+(f.type==='blackIce'?` • ${String(f.iceId||'ICE').toUpperCase()} • REZ ${f.rez}`:'')+(f.controlled?' • CONTROLADO':'')+(f.identified?' • IDENTIFICADO':''):'não revelado'}</small></div></div>`}).join('');"
        render_new = (
            "const conn=new Set(connectedFloorIndices(s));"
            + "$('#netArchitecture').innerHTML=s.floors.map((f,i)=>{const visible=Array.isArray(s.edges)&&s.edges.length?f.revealed:f.revealed||i<=s.currentFloor,canMove=s.jackedIn&&conn.has(i)&&i!==s.currentFloor;return `<div class=\"net-floor ${i===s.currentFloor?'current':''} ${visible?'':'hidden-floor'}\"><span>${esc(f.floor||i+1)}</span><div><b>${visible?esc(f.label):'???'}</b><small>${visible?(f.dv?'DV '+f.dv:'')+(f.type==='blackIce'?` • ${String(f.iceId||'ICE').toUpperCase()} • REZ ${f.rez}`:'')+(f.controlled?' • CONTROLADO':'')+(f.identified?' • IDENTIFICADO':''):'não revelado'}</small></div>${canMove?`<button class=\"small\" data-net-move=\"${i}\" type=\"button\">IR → ${esc(f.floor||i+1)}</button>`:''}</div>`}).join('');"
            + "$('#netArchitecture').querySelectorAll('[data-net-move]').forEach(b=>b.onclick=()=>this.moveFloor(Number(b.dataset.netMove)));"
        )
        if render_old in njs and 'data-net-move' not in njs:
            njs = njs.replace(render_old, render_new, 1)

        activate_old = "else setSourceArchitectureFloor(state,nodeIndex);c.campaignState.activeNetArchitecture="
        activate_new = "else if(!architecture.accessPoint){const mv=setSourceArchitectureFloor(state,nodeIndex);if(!mv.ok){this.toast('Posição NET não conectada.');return false;}}c.campaignState.activeNetArchitecture="
        if activate_old in njs:
            njs = njs.replace(activate_old, activate_new, 1)
        elif activate_new not in njs:
            raise RuntimeError('NET source activation anchor missing')

        persist_old = "if(out?.ok===false)this.toast(`Motor recusou NET Action: ${out.error||'transição inválida'}`);else this.mirrorStreetStoriesRuntime(action,evidence);return out?.ok!==false"
        persist_new = "if(out?.ok!==true){if(this.state&&before){for(const k of Object.keys(this.state))delete this.state[k];Object.assign(this.state,before);}this.toast(`Motor recusou NET Action: ${out?.error||out?.reason||'transição inválida'}`);return false}this.mirrorStreetStoriesRuntime(action,evidence);return true"
        if persist_old in njs:
            njs = njs.replace(persist_old, persist_new, 1)
        elif persist_new not in njs:
            raise RuntimeError('NET persistence anchor missing')

        add_log_old = "  addLog(text){"
        move_method = (
            "  async moveFloor(targetIdx){"
            + "const s=this.ensure();if(!this.rank()||!s?.jackedIn)return this.toast('Faça Jack In primeiro.');"
            + "const before=structuredClone(s),out=moveToFloor(s,targetIdx);"
            + "if(!out.ok)return this.toast(out.reason==='unconnected-floor'?'Posição não conectada na arquitetura.':out.reason==='password-blocked'?'Password bloqueia este avanço.':out.reason==='black-ice-blocked'?'Black ICE bloqueia este avanço.':'Movimento bloqueado.');"
            + "this.addLog(`Moveu para andar ${s.floors[out.floorIndex]?.floor||out.floorIndex+1}.`);"
            + "const ok=await this.persist('net_advance',before,{targetFloor:out.floorIndex,nodeId:out.nodeId,connectedMove:true});"
            + "if(!ok){for(const k of Object.keys(s))delete s[k];Object.assign(s,before);}"
            + "this.render();"
            + "}\n"
        )
        if add_log_old in njs and 'async moveFloor(' not in njs:
            njs = njs.replace(add_log_old, move_method + add_log_old, 1)

        netrun_js.write_text(njs, encoding='utf-8')
        print('Patched web/app/netrun.js with Single Shot Pack architectures and graph navigation')

    sheets_js = app / 'sheets.js'
    if sheets_js.exists():
        js = sheets_js.read_text(encoding='utf-8')

        imp_combat_old = "import {resolveSpeedheal} from '../adapter/cpred_combat.js';"
        imp_combat_new = "import {resolveSpeedheal,rollD10Critical,rollDamage} from '../adapter/cpred_combat.js';"
        if imp_combat_old in js and 'rollD10Critical' not in js:
            js = js.replace(imp_combat_old, imp_combat_new, 1)

        imp_lw_old = "import {ensureLivingWorldV3State,livingWorldMasterContext,livingWorldPlayerBrief,consumeLivingWorldMasterEvents} from '../adapter/cpred_living_world_v3.js';"
        imp_lw_new = "import {ensureLivingWorldV3State,livingWorldMasterContext,livingWorldPlayerBrief,consumeLivingWorldMasterEvents,advanceLivingWorldV3} from '../adapter/cpred_living_world_v3.js';"
        if imp_lw_old in js and 'advanceLivingWorldV3' not in js:
            js = js.replace(imp_lw_old, imp_lw_new, 1)

        imp_anchor = "import {humanityProfile} from '../adapter/cpred_humanity.js';"
        imp_new = imp_anchor + "\nimport {THERAPIES,THERAPY_DURATION_MINUTES,startTherapy,resolveTherapy} from '../adapter/cpred_therapy.js';"
        if imp_anchor in js and 'cpred_therapy.js' not in js:
            js = js.replace(imp_anchor, imp_new, 1)

        bind_anchor = "$('#interfaceRedToggle')?.addEventListener('click',()=>this.toggleInterfaceRed());"
        bind_new = bind_anchor + "\n    $('#allyControlMode')?.addEventListener('change',e=>this.setAllyControlMode(e.target.value));$('#allyCurationSendBtn')?.addEventListener('click',()=>this.sendAllyCuration());"
        if bind_anchor in js and 'setAllyControlMode' not in js:
            js = js.replace(bind_anchor, bind_new, 1)

        sheet_anchor = "    this.renderRoleAbility();\n  }"
        sheet_new = "    this.renderRoleAbility();\n    this.renderTherapyPanel(c);\n  }"
        if sheet_anchor in js and 'this.renderTherapyPanel(c);' not in js:
            js = js.replace(sheet_anchor, sheet_new, 1)

        ctx_anchor = "const base=livingWorldMasterContext(w.livingWorld,{clock,locationId,weather:w.weather,playerName:c.name||'Edgerunner'}),adventure=this.adventureController?.buildContextText(c)||'';return [base,adventure].filter(Boolean).join('\\n\\n')"
        ctx_new = (
            "const base=livingWorldMasterContext(w.livingWorld,{clock,locationId,weather:w.weather,playerName:c.name||'Edgerunner'}),adventure=this.adventureController?.buildContextText(c)||'',ac=this.ensureAllyControl(c),members=this.groupMembers(c),memberLines=members.map(m=>`- ${m.name} (${this.memberMode(c,m.memberId)}): sugestão=\"${this.memberSuggestion(m,c)}\"`).join('\\n'),pendingProps=(ac.proposals||[]).filter(p=>p.status==='pending').map(p=>`- [${p.memberName}] ${p.suggestion} (PENDENTE)`).join('\\n'),allyLine=members.length?`CONTROLE INDIVIDUAL DE ALIADOS:\\n${memberLines}${pendingProps?`\\nPROPOSTAS PENDENTES:\\n${pendingProps}`:''}`:`CONTROLE DE ALIADOS (PADRÃO): ${this.allyControlMode(c)}`;return [base,adventure,allyLine].filter(Boolean).join('\\n\\n')"
        )
        if ctx_anchor in js and 'CONTROLE INDIVIDUAL DE ALIADOS:' not in js:
            js = js.replace(ctx_anchor, ctx_new, 1)

        sess_anchor = "npcBox.querySelectorAll('[data-session-npc]').forEach(btn=>btn.onclick=()=>{const key=btn.dataset.sessionNpc,n=npcs.find(x=>this.sceneNpcKey(x)===key);if(n)this.openNpcVisual(n)})}"
        sess_new = sess_anchor + "\n    this.renderAllyControls(c);"
        if sess_anchor in js and 'this.renderAllyControls(c);' not in js:
            js = js.replace(sess_anchor, sess_new, 1)

        send_old = "async sendSession(){"
        send_new = "async sendSession(allyCommand=null){"
        turn_old = "const input=$('#sessionActionInput'),mode=$('#sessionChannel')?.value||'PLAYER_ACTION',text=input?.value.trim();"
        turn_new = "const input=$('#sessionActionInput'),mode=allyCommand?'PLAYER_ACTION':($('#sessionChannel')?.value||'PLAYER_ACTION'),text=allyCommand?('[ALIADO '+allyCommand.memberId+'] '+allyCommand.actionText):input?.value.trim();"
        bridge_old = "this.bridge.playerAction({text,worldContext,importance:'climax'})"
        bridge_new = "this.bridge.playerAction({text,worldContext,importance:'climax',characterId:acting?.characterId,...(allyCommand?{allyCommand}:{})})"
        result_old = "if(!out?.ok)throw new Error(out?.error||'Falha no turno');"
        result_new = "if(allyCommand&&this.bridge.isRealCore){const latest=await this.bridge.loadCharacter(acting?.characterId);if(latest&&this.character()===acting){for(const key of Object.keys(acting))delete acting[key];Object.assign(acting,latest);}}if(!out?.ok)throw new Error(out?.error||out?.reason||'Falha no turno');"
        for old,new in ((send_old,send_new),(turn_old,turn_new),(bridge_old,bridge_new),(result_old,result_new)):
            if new not in js:
                if js.count(old)!=1: raise RuntimeError('Ally action turn anchor missing or ambiguous: '+old[:70])
                js=js.replace(old,new,1)

        methods_anchor = "  roleAbilitySummary(c){"
        therapy_and_ally_methods = """  ensureAllyControl(c=this.character(),write=false){
    const raw=c?.campaignState?.allyControl||{};
    const ac={...raw,byMember:raw.byMember&&typeof raw.byMember==='object'&&!Array.isArray(raw.byMember)?structuredClone(raw.byMember):{},proposals:Array.isArray(raw.proposals)?structuredClone(raw.proposals):[],usedAuthorizations:Array.isArray(raw.usedAuthorizations)?[...raw.usedAuthorizations]:[]};
    if(c&&write){c.campaignState=c.campaignState||{};c.campaignState.allyControl=ac;}
    return ac;
  }
  allySceneId(c=this.character()){return String(c?.worldPosition?.sceneId||c?.worldPosition?.poiCode||c?.worldPosition?.district||'street');}
  groupMembers(c=this.character()){
    if(!c)return[];
    const seen=new Set(),out=[];
    const push=(m)=>{if(!m?.memberId||seen.has(m.memberId))return;seen.add(m.memberId);out.push(m);};
    for(const n of (this.atlas?.currentNpcs||[])){
      if(n.disposition==='friendly')push({memberId:String(n.enemyId||n.tokenId||n.id||n.name),name:n.name||'Aliado',role:n.role||'aliado',origin:'cena'});
    }
    for(const a of (c.roleAbilityState?.backup?.allies||[])){
      push({memberId:String(a.tokenId||a.id||a.name),name:a.name||'Backup',role:a.role||'lawman_backup',origin:'backup'});
    }
    for(const tm of (c.roleAbilityState?.teamMembers||[])){
      push({memberId:String(tm.id||tm.job||tm.name),name:tm.name||String(tm.job||'Equipe').replaceAll('_',' '),role:tm.job||'exec_team',origin:'equipe'});
    }
    for(const r of (Array.isArray(this.rosterCharacters)?this.rosterCharacters:[])){
      if(r?.characterId&&r.characterId!==c.characterId){
        push({memberId:String(r.characterId),name:r.name||'Edgerunner',role:r.role||'edgerunner',origin:'grupo'});
      }
    }
    return out;
  }
  memberMode(c,memberId){
    const ac=this.ensureAllyControl(c),m=String(ac.byMember[memberId]?.mode||this.allyControlMode(c)).toUpperCase();
    return ['EU','MESTRE','MESTRE COM CURADORIA'].includes(m)?m:'MESTRE';
  }
  memberSuggestion(m,c){
    const ac=this.ensureAllyControl(c);
    const pending=(ac.proposals||[]).find(p=>p.memberId===m.memberId&&p.status==='pending');
    if(pending)return pending.suggestion;
    const inCombat=Boolean(c?.combatState?.flow?.active);
    const ps=c?.combatState?.player||{},hp=Number(ps.hp??c?.derived?.hp??40),maxHp=Number(ps.maxHp??c?.derived?.maxHp??40);
    const p=c?.worldPosition||{},loc=p.poiCode||p.sceneId||p.district||'Night City';
    const role=String(m.role||'').toLowerCase();
    if(hp<Math.ceil(maxHp/2)&&(role==='medtech'||role==='paramedic'))return `${m.name} sugere estabilizar ${c?.name||'o líder'} imediatamente em ${loc}.`;
    if(inCombat){
      if(role==='netrunner')return `${m.name} sugere invadir o nó local em ${loc} e desligar defesas.`;
      if(role==='solo'||role==='lawman_backup')return `${m.name} sugere suprimir o alvo prioritário em ${loc} para abrir flanco.`;
      return `${m.name} sugere buscar cobertura em ${loc} e coordenar fogo cruzado.`;
    }
    if(role==='medtech')return `${m.name} sugere revisar ferimentos e preparar fármacos antes de avançar em ${loc}.`;
    if(role==='fixer'||role==='media')return `${m.name} sugere consultar contatos locais em ${loc} sobre rumores e preços.`;
    if(role==='tech')return `${m.name} sugere inspecionar equipamentos e pontos de acesso em ${loc}.`;
    return `${m.name} sugere cobrir a retaguarda em ${loc} e observar movimentações suspeitas.`;
  }
  allyControlMode(c=this.character()){
    const m=String(c?.campaignState?.session?.allyControlMode||'MESTRE').toUpperCase();
    return ['EU','MESTRE','MESTRE COM CURADORIA'].includes(m)?m:'MESTRE';
  }
  async setAllyControlMode(mode){
    const c=this.character();if(!c)return;
    const valid=['EU','MESTRE','MESTRE COM CURADORIA'].includes(String(mode||'').toUpperCase())?String(mode).toUpperCase():'MESTRE';
    const s=this.sessionState(c);s.allyControlMode=valid;
    await this.saveSession(c);this.renderAllyControls(c);
    this.toast(`Modo padrão de aliados: ${valid}.`);
  }
  async setMemberAllyMode(memberId,name,mode){
    const c=this.character();if(!c||!memberId)return;
    const valid=['EU','MESTRE','MESTRE COM CURADORIA'].includes(String(mode||'').toUpperCase())?String(mode).toUpperCase():'MESTRE';
    const before=structuredClone(c),ac=this.ensureAllyControl(c,true),now=Number(c.campaignState?.worldClock?.elapsedMinutes||0);
    ac.byMember[memberId]={memberId,name:name||memberId,mode:valid,updatedAtMinute:now};
    const out=await this.bridge.commitMechanic('ally_mode_set',c,{memberId,mode:valid},'ally_control');
    if(out?.ok!==true){for(const k of Object.keys(c))delete c[k];Object.assign(c,before);this.renderSession();return this.toast(`Motor recusou modo de aliado: ${out.error||'transição inválida'}`);}
    this.renderSession();this.toast(`${name||memberId}: modo ${valid}.`);
  }
  async enqueueMemberProposal(memberId,name,suggestion){
    const c=this.character();if(!c||!memberId)return;
    const before=structuredClone(c),ac=this.ensureAllyControl(c,true),now=Number(c.campaignState?.worldClock?.elapsedMinutes||0);
    ac.byMember[memberId]=ac.byMember[memberId]||{memberId,name:name||memberId,mode:'MESTRE COM CURADORIA',updatedAtMinute:now};
    const propId=`prop-${Date.now()}-${Math.floor(Math.random()*1000)}`;
    ac.proposals.push({id:propId,memberId,memberName:name||memberId,mode:'MESTRE COM CURADORIA',suggestion:suggestion||'Aguardar posição tática',sceneId:this.allySceneId(c),status:'pending',createdAtMinute:now});
    const out=await this.bridge.commitMechanic('ally_proposal_enqueue',c,{memberId,proposalId:propId},'ally_control');
    if(out?.ok!==true){for(const k of Object.keys(c))delete c[k];Object.assign(c,before);this.renderSession();return this.toast(`Motor recusou proposta: ${out.error||'exige MESTRE COM CURADORIA'}`);}
    this.renderSession();this.toast(`Proposta enfileirada para ${name||memberId}.`);
  }
  async resolveMemberProposal(propId,approve){
    const c=this.character();if(!c||!propId||this.sessionBusy)return;
    const before=structuredClone(c),ac=this.ensureAllyControl(c,true),prop=ac.proposals.find(p=>p.id===propId&&p.status==='pending');
    if(!prop||prop.sceneId!==this.allySceneId(c)){for(const k of Object.keys(c))delete c[k];Object.assign(c,before);return this.toast('Proposta pertence a outra cena.');}
    prop.status=approve?'approved':'rejected';prop.resolvedAtMinute=Number(c.campaignState?.worldClock?.elapsedMinutes||0);
    const action=approve?'ally_proposal_approve':'ally_proposal_reject';
    try{
      const out=await this.bridge.commitMechanic(action,c,{memberId:prop.memberId,proposalId:propId},'ally_control');
      if(out?.ok!==true)throw new Error(out?.error||out?.reason||'transição inválida');
    }catch(err){for(const k of Object.keys(c))delete c[k];Object.assign(c,before);this.renderSession();return this.toast(err.message);}
    this.renderSession();
    if(approve){await this.sendSession({memberId:prop.memberId,proposalId:prop.id,authId:prop.id,sceneId:prop.sceneId,actionText:prop.suggestion});}
    else this.toast(`Proposta de ${prop.memberName} rejeitada.`);
  }
  async commandMemberAsPlayer(memberId,name){
    const c=this.character();if(!c||!memberId||this.sessionBusy||this.memberMode(c,memberId)!=='EU')return;
    const actionText=window.prompt(`Qual ação ${name} deve realizar?`,this.memberSuggestion({memberId,name},c))?.trim();
    if(!actionText)return;
    if(!this.ensureAllyControl(c).byMember[memberId]){await this.setMemberAllyMode(memberId,name,'EU');if(this.memberMode(c,memberId)!=='EU'||!this.ensureAllyControl(c).byMember[memberId])return;}
    await this.sendSession({memberId,authId:crypto.randomUUID(),sceneId:this.allySceneId(c),actionText});
  }
  renderAllyControls(c=this.character()){
    const mode=this.allyControlMode(c),sel=$('#allyControlMode'),hint=$('#allyControlModeHint'),bar=$('#allyCurationBar'),listEl=$('#allyMembersList');
    if(sel&&sel.value!==mode)sel.value=mode;
    if(hint)hint.textContent=mode==='EU'?'Você comanda diretamente as ações dos aliados.':mode==='MESTRE COM CURADORIA'?'O Mestre propõe ações; execução exige aprovação explícita.':'Mestre controla aliados autonomamente.';
    if(bar)bar.classList.add('hidden');
    if(listEl){
      const members=this.groupMembers(c),ac=this.ensureAllyControl(c);
      listEl.innerHTML=members.length?members.map(m=>{
        const mm=this.memberMode(c,m.memberId),sug=this.memberSuggestion(m,c);
        const pending=(ac.proposals||[]).filter(p=>p.memberId===m.memberId&&p.status==='pending');
        const propsHtml=pending.map(p=>`<div class="ally-proposal-row"><span>${esc(p.suggestion)}</span><button class="primary" data-ally-approve="${esc(p.id)}" type="button">APROVAR</button><button class="danger" data-ally-reject="${esc(p.id)}" type="button">REJEITAR</button></div>`).join('');
        const extraBtn=mm==='EU'?`<button class="small" data-ally-command="${esc(m.memberId)}" data-ally-name="${esc(m.name)}" type="button">COMANDAR (EU)</button>`:mm==='MESTRE COM CURADORIA'?`<button class="small" data-ally-propose="${esc(m.memberId)}" data-ally-name="${esc(m.name)}" type="button">PROPOR AÇÃO</button>`:'';
        return `<div class="ally-member-card"><div><b>${esc(m.name)}</b> <small>(${esc(m.role)})</small><div class="rule-note">Sugestão: ${esc(sug)}</div></div><div class="action-row"><select data-ally-member-mode="${esc(m.memberId)}" data-ally-name="${esc(m.name)}"><option value="MESTRE" ${mm==='MESTRE'?'selected':''}>MESTRE</option><option value="EU" ${mm==='EU'?'selected':''}>EU</option><option value="MESTRE COM CURADORIA" ${mm==='MESTRE COM CURADORIA'?'selected':''}>MESTRE COM CURADORIA</option></select>${extraBtn}</div>${propsHtml}</div>`;
      }).join(''):'<div class="empty-inline">Nenhum aliado na cena/equipe para controle individual.</div>';
      listEl.querySelectorAll('[data-ally-member-mode]').forEach(s=>s.onchange=()=>this.setMemberAllyMode(s.dataset.allyMemberMode,s.dataset.allyName,s.value));
      listEl.querySelectorAll('[data-ally-propose]').forEach(b=>b.onclick=()=>this.enqueueMemberProposal(b.dataset.allyPropose,b.dataset.allyName,this.memberSuggestion({memberId:b.dataset.allyPropose,name:b.dataset.allyName},c)));
      listEl.querySelectorAll('[data-ally-approve]').forEach(b=>b.onclick=()=>this.resolveMemberProposal(b.dataset.allyApprove,true));
      listEl.querySelectorAll('[data-ally-reject]').forEach(b=>b.onclick=()=>this.resolveMemberProposal(b.dataset.allyReject,false));
      listEl.querySelectorAll('[data-ally-command]').forEach(b=>b.onclick=()=>this.commandMemberAsPlayer(b.dataset.allyCommand,b.dataset.allyName));
    }
  }
  async sendAllyCuration(){
    const input=$('#allyCurationInput'),actionInput=$('#sessionActionInput'),text=input?.value.trim();
    if(!text)return this.toast('Digite a aprovação ou diretriz para os aliados.');
    return this.toast('Aprove uma proposta individual na lista de aliados.');
  }
  findMedtechClinicians(c=this.character()){
    const list=[];
    for(const n of (this.atlas?.currentNpcs||[])){
      const hasTech=Number.isFinite(Number(n.stats?.TECH)),hasMed=Number.isFinite(Number(n.skills?.medical_tech));
      if(n.disposition!=='hostile'&&String(n.role||'').toLowerCase()==='medtech'&&String(n.tokenId||n.id||n.name)!==String(c?.characterId||'')&&hasTech&&hasMed){
        list.push({id:String(n.tokenId||n.id||n.name),name:n.name||'Medtech da Cena',role:'medtech',tech:Number(n.stats.TECH),medicalTech:Number(n.skills.medical_tech)});
      }
    }
    const roster=Array.isArray(this.rosterCharacters)?this.rosterCharacters:[];
    for(const r of roster){
      if(r?.characterId&&r.characterId!==c?.characterId&&String(r.role||'').toLowerCase()==='medtech'){
        list.push({id:r.characterId,name:r.name||'Medtech da Equipe',role:'medtech',tech:null,medicalTech:null,fromRoster:true});
      }
    }
    if(!list.some(x=>x.fromRoster)){
      const sel=$('#characterSelect');
      if(sel&&typeof this.bridge?.loadCharacter==='function'){
        for(const opt of sel.options){
          if(opt.value&&opt.value!==c?.characterId&&/medtech/i.test(opt.textContent||'')){
            list.push({id:opt.value,name:opt.textContent.trim(),role:'medtech',tech:null,medicalTech:null,fromRoster:true});
          }
        }
      }
    }
    return list;
  }
  renderTherapyPanel(c=this.character()){
    const box=$('#sheetTherapyBox');if(!c||!box)return;
    if(!this._rosterFetching&&typeof this.bridge?.listCharacters==='function'){
      this._rosterFetching=true;
      Promise.resolve(this.bridge.listCharacters()).then(rows=>{
        const prev=JSON.stringify((this.rosterCharacters||[]).map(x=>[x.characterId,x.role]));
        this.rosterCharacters=Array.isArray(rows)?rows:[];
        const next=JSON.stringify(this.rosterCharacters.map(x=>[x.characterId,x.role]));
        if(prev!==next){this.renderTherapyPanel(this.character());this.renderAllyControls(this.character());}
      }).catch(()=>{}).finally(()=>{this._rosterFetching=false;});
    }
    const clock=normalizeWorldClock(c.campaignState?.worldClock||{}),now=Number(clock.elapsedMinutes||0);
    const therapyState=c.campaignState?.therapy||{},plan=therapyState.activePlan||null;
    const addictions=Object.entries(c.campaignState?.streetDrugs?.addictions||{}).filter(([,v])=>v).map(([id])=>id);
    const human=humanityProfile({baseEmp:Number(c.stats?.EMP||0),currentHumanity:Number(c.derived?.humanity??Number(c.stats?.EMP||0)*10),cyberware:Array.isArray(c.cyberware)?c.cyberware:[]});
    if(plan){
      const def=THERAPIES[plan.therapyId]||{name:plan.therapyId},rem=Math.max(0,Number(plan.completesAtMinute||0)-now),days=Math.ceil(rem/(24*60));
      box.innerHTML=`<p class="rule-note"><b>Terapia em andamento:</b> ${esc(def.name)} • Profissional: ${esc(plan.clinicianName||plan.clinicianId)} • DV ${Number(def.dv||15)} • faltam ${rem>0?`${days} dia(s)`:'0 min (pronta)'}.</p><div class="action-row"><button class="primary" id="therapyResolveBtn" type="button">AVANÇAR 7 DIAS E RESOLVER</button></div>`;
      box.querySelector('#therapyResolveBtn')?.addEventListener('click',()=>this.resolveHumanityTherapy());
      return;
    }
    const clinicians=this.findMedtechClinicians(c);
    const clinicianHtml=clinicians.length?`<select id="therapyClinicianSelect" aria-label="Profissional Medtech">${clinicians.map((cl,idx)=>`<option value="${idx}">${esc(cl.name)} (Medtech${cl.tech!=null?` • TECH ${cl.tech} + MedTech ${cl.medicalTech}`:''})</option>`).join('')}</select>`:'<div class="empty-inline">Nenhum Medtech aliado ou na equipe (autoterapia proibida pelo Core p.229).</div>';
    const drugSelect=addictions.length?`<select id="therapyAddictionSelect" aria-label="Dependência para terapia">${addictions.map(id=>`<option value="${esc(id)}">${esc(STREET_DRUGS[id]?.name||id)}</option>`).join('')}</select>`:'<select id="therapyAddictionSelect" class="hidden"></select>';
    box.innerHTML=`<div class="therapy-controls">${clinicianHtml}<select id="therapyTypeSelect" aria-label="Tipo de terapia"><option value="humanity_standard">Standard Humanity Loss • 500eb • DV15 • +2d6 HUM</option><option value="humanity_extreme">Extreme Humanity Loss • 1.000eb • DV17 • +4d6 HUM</option>${addictions.length?'<option value="addiction">Addiction Therapy • 1.000eb • DV15</option>':''}</select>${drugSelect}<button class="primary" id="therapyStartBtn" type="button" ${clinicians.length?'':'disabled'}>INICIAR TERAPIA (7 DIAS)</button></div><small class="rule-note">HUM atual ${human.humanity}/${human.maxHumanity} • Saldo ${Number(c.economy?.eurobucks||0)}eb • Requer Medtech diferente do paciente.</small>`;
    const typeSel=box.querySelector('#therapyTypeSelect'),drugSel=box.querySelector('#therapyAddictionSelect');
    typeSel?.addEventListener('change',()=>{if(drugSel)drugSel.classList.toggle('hidden',typeSel.value!=='addiction'||!addictions.length);});
    box.querySelector('#therapyStartBtn')?.addEventListener('click',()=>this.startHumanityTherapy());
  }
  async startHumanityTherapy(){
    const c=this.character();if(!c)return;
    const before=structuredClone(c);
    try{
      const clinicians=this.findMedtechClinicians(c),cIdx=Number($('#therapyClinicianSelect')?.value||0),clinician=clinicians[cIdx];
      if(!clinician)return this.toast('Terapia exige um profissional Medtech real na cena ou equipe.');
      if(clinician.fromRoster&&typeof this.bridge?.loadCharacter==='function'){
        const loaded=await this.bridge.loadCharacter(clinician.id).catch(()=>null);
        if(loaded){
          const medInfo=validateMedicineAllocation(loaded.roleAbilityState?.medicine||{},Number(loaded.roleAbilityRank||4));
          if(!medInfo?.ok)return this.toast('Alocação Medicine do profissional inválida.');
          clinician.tech=Number(loaded.stats?.TECH);
          clinician.medicalTech=Number.isFinite(Number(medInfo?.medicalTechSkill))?Number(medInfo.medicalTechSkill):Number(loaded.skills?.medical_tech??loaded.skills?.paramedic);
        }
      }
      if(!Number.isFinite(clinician.tech)||!Number.isFinite(clinician.medicalTech))return this.toast('Atributos TECH/Medical Tech do Medtech indisponíveis.');
      const therapyId=$('#therapyTypeSelect')?.value||'humanity_standard',def=THERAPIES[therapyId];if(!def)return;
      const cash=Number(c.economy?.eurobucks||0);if(cash<def.cost)return this.toast(`Eurobucks insuficientes: precisa de ${def.cost}eb.`);
      const clock=normalizeWorldClock(c.campaignState?.worldClock||{}),addictionDrugId=therapyId==='addiction'?($('#therapyAddictionSelect')?.value||null):null;
      const started=startTherapy({therapyId,clinicianId:clinician.id,patientId:c.characterId||'player',clinicianRole:'medtech',startedAtMinute:Number(clock.elapsedMinutes||0),addictionDrugId});
      if(!started.ok)return this.toast(`Não foi possível iniciar terapia: ${started.reason}`);
      started.plan.clinicianName=clinician.name;started.plan.clinicianTech=Number(clinician.tech);started.plan.clinicianMedicalTech=Number(clinician.medicalTech);
      c.economy=c.economy||{};c.economy.eurobucks=cash-def.cost;
      c.campaignState=c.campaignState||{};c.campaignState.therapy=c.campaignState.therapy||{history:[]};c.campaignState.therapy.activePlan=started.plan;
      const out=await this.bridge.commitMechanic('therapy_start',c,{therapyId,cost:def.cost,clinicianId:clinician.id,patientId:started.plan.patientId,clinicianRole:'medtech',startedAtMinute:started.plan.startedAtMinute,completesAtMinute:started.plan.completesAtMinute},'therapy');
      if(out?.ok!==true)throw new Error(out?.error||out?.reason||'transição inválida');
      this.render();this.toast(`Terapia iniciada com ${clinician.name} (${def.name}) por ${def.cost}eb.`);
    }catch(err){
      for(const k of Object.keys(c))delete c[k];Object.assign(c,before);
      this.render();this.toast(`Motor recusou terapia: ${err?.message||'falha na operação'}`);
    }
  }
  async resolveHumanityTherapy(){
    const c=this.character();if(!c)return;
    const plan=c.campaignState?.therapy?.activePlan;if(!plan)return;
    const before=structuredClone(c);
    try{
      const clock=normalizeWorldClock(c.campaignState?.worldClock||{}),now=Number(clock.elapsedMinutes||0),delta=Math.max(0,Math.ceil(Number(plan.completesAtMinute||0)-now));
      const adv=delta>0?advanceWorldClock(clock,delta):{ok:true,after:clock},nextClock=adv?.ok&&adv.after?adv.after:clock;
      c.campaignState.worldClock=nextClock;
      if(c.campaignState.worldSystems?.livingWorld){
        const p=c.worldPosition||{},loc=p.poiCode||p.sceneId||p.district||null;
        const lwRes=advanceLivingWorldV3(c.campaignState.worldSystems.livingWorld,{toMinute:Number(nextClock.elapsedMinutes||0),locationId:loc,weather:c.campaignState.worldSystems.weather,activeActorIds:(this.atlas?.currentNpcs||[]).map(n=>n.tokenId||n.id).filter(Boolean),protectedActorIds:this.groupMembers(c).map(m=>m.memberId)});
        if(!lwRes?.ok||!lwRes.state)throw new Error('Mundo vivo não avançou');c.campaignState.worldSystems.livingWorld=lwRes.state;
      }
      const def=THERAPIES[plan.therapyId]||{humanityDice:0};
      const d10=rollD10Critical();const d6s=def.humanityDice>0?rollDamage(def.humanityDice).rolls:[];
      const res=resolveTherapy({plan,nowMinute:Number(nextClock.elapsedMinutes||0),tech:Number(plan.clinicianTech||0),medicalTech:Number(plan.clinicianMedicalTech||0),currentHumanity:Number(c.derived?.humanity??Number(c.stats?.EMP||0)*10),baseEmp:Number(c.stats?.EMP||0),cyberware:Array.isArray(c.cyberware)?c.cyberware:[],streetDrugState:c.campaignState?.streetDrugs||{},roll:d10,humanityRolls:d6s});
      if(!res.ok)throw new Error(res.reason||'terapia não resolvida');
      c.derived=c.derived||{};c.derived.humanity=res.newHumanity;
      c.campaignState.streetDrugs=res.state;
      c.campaignState.therapy.activePlan=null;
      c.campaignState.therapy.history=Array.isArray(c.campaignState.therapy.history)?c.campaignState.therapy.history:[];
      c.campaignState.therapy.history.push({therapyId:plan.therapyId,success:res.success,total:res.total,dv:res.dv,humanityRegained:res.humanityRegained,atMinute:Number(nextClock.elapsedMinutes||0)});
      const out=await this.bridge.commitMechanic('therapy_resolve',c,{therapyId:plan.therapyId,success:res.success,humanityRegained:res.humanityRegained,newHumanity:res.newHumanity,nowMinute:Number(nextClock.elapsedMinutes||0),d10First:d10.first,d10Extra:d10.extra,d10Total:d10.total,d6Rolls:d6s},'therapy');
      if(out?.ok!==true)throw new Error(out?.error||out?.reason||'transição inválida');
      document.dispatchEvent(new CustomEvent('barbara:world-pulse',{detail:{reason:'therapy-week-advance',after:nextClock}}));
      this.render();this.toast(res.success?`Terapia concluída: +${res.humanityRegained} HUM (atual ${res.newHumanity}).`:`Terapia falhou no teste (total ${res.total} vs DV ${res.dv}).`);
    }catch(err){
      for(const k of Object.keys(c))delete c[k];Object.assign(c,before);
      this.render();this.toast(`Motor recusou resolução da terapia: ${err?.message||'falha na operação'}`);
    }
  }
"""
        if 'renderTherapyPanel(c=this.character())' not in js:
            if methods_anchor not in js:
                raise RuntimeError('Expected roleAbilitySummary anchor not found in sheets.js')
            js = js.replace(methods_anchor, therapy_and_ally_methods + methods_anchor, 1)

        sheets_js.write_text(js, encoding='utf-8')
        print('Patched web/app/sheets.js with Official Medtech Therapy and Per-Member Ally Control')
