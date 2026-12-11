import {CyberpunkAdventureController as BaseController} from './cyberpunk_adventure_controller.js';
import {AdventureEngine,AdventureRuntime,AdventureRegistry,AdventureValidator,StartMode,migrateAdventureState,AdventurePersistence} from './adventure_engine_v2.js';
import {CYBERPUNK_RULE_ACTIONS} from './cyberpunk_host_adapters.js';
import {createTheJacketCampaignPort} from './cemk_the_jacket_campaign_port.js';

const clone=v=>v==null?v:JSON.parse(JSON.stringify(v));

export class CyberpunkAdventureController extends BaseController {
  constructor(options={}){
    super(options);
    this.registry=new AdventureRegistry({validator:new AdventureValidator({knownRuleActions:CYBERPUNK_RULE_ACTIONS})});
    
    // Resolve durable character loader from host bridge if explicitly provided and available
    const nativeLoader = typeof options.loadSavedCharacter === 'function' ? options.loadSavedCharacter :
      (typeof options.bridge?.loadCharacter === 'function' ? (async (opts) => {
        const id = typeof opts === 'string' ? opts : opts?.characterId;
        const out = await options.bridge.loadCharacter(id);
        return out?.character ?? out;
      }) : (typeof globalThis.MotorBarbaraCore?.characters?.get === 'function' ? (async (opts) => {
        const id = typeof opts === 'string' ? opts : opts?.characterId;
        return globalThis.MotorBarbaraCore.characters.get(id);
      }) : null));

    // requireDurableSave is strictly fail-closed: requires explicit durable reader
    const requireDurableSave = options.requireDurableSave ?? Boolean(nativeLoader);

    const defaultWallet = options.wallet || options.bridge?.wallet || (
      typeof options.bridge?.walletCreditMissionReward === 'function' ? {
        getTransaction: (req) => options.bridge.walletGetTransaction?.(req),
        creditMissionReward: (req) => options.bridge.walletCreditMissionReward(req)
      } : null
    );
    const defaultVerifyReward = options.verifyTheJacketRewardEligibility || (
      typeof options.bridge?.verifyRewardEligibility === 'function'
        ? (req) => options.bridge.verifyRewardEligibility(req)
        : null
    );
    const defaultVerifyWorldTime = options.verifyTheJacketWorldTimeAdvance || (
      typeof options.bridge?.verifyWorldTimeAdvance === 'function'
        ? (req) => options.bridge.verifyWorldTimeAdvance(req)
        : null
    );

    this.theJacket=createTheJacketCampaignPort({
      getCharacter:()=>this.character(),
      saveCharacter:(c,opts)=>this.saveCharacter?.(c,opts),
      loadSavedCharacter:nativeLoader,
      requireDurableSave,
      rulesAdapter:this.rulesAdapter,
      wallet:defaultWallet,
      accountId:options.walletAccountId||null,
      verifyRewardEligibility:defaultVerifyReward,
      verifyWorldTimeAdvance:defaultVerifyWorldTime
    });
  }

  // Production narrator receives public/discovered state only, never sealed GM payload.
  buildContextObject(c=this.character(),options={}){
    const ctx=super.buildContextObject(c,options);
    if(!ctx)return ctx;
    const safe=JSON.parse(JSON.stringify(ctx));
    delete safe.gmKnowledge;
    const jacket=this.theJacket?.aiContext();
    if(jacket)safe.theJacket=jacket;
    return safe;
  }

  // Explicit player/Rules Engine entry points. Narrator output never invokes these.
  theJacketSnapshot(){return this.theJacket.snapshot()}
  theJacketTransition(next,opts={}){return this.theJacket.transition(next,opts)}
  theJacketAdvanceDowntime(days,opts={}){return this.theJacket.advanceDowntime(days,opts)}
  theJacketResolveRule(contractId,opts={}){return this.theJacket.resolveRule(contractId,opts)}
  theJacketResolveDowntime(opts={}){return this.theJacket.resolveDowntime(opts)}
  theJacketResolveEconomy(request,opts={}){return this.theJacket.resolveEconomy(request,opts)}

  // BEGIN CPRED AUDITED WORLD CLOCK BRIDGE
  // Serialize host notifications: runtime() restores a fresh snapshot per call.
  notify(type,payload={}){
    const character=this.character();
    const run=async()=>{
      if(!character||this.character()!==character)return [];
      if(type==='ON_COMBAT_ROUND')return this.applyAuditedCombatRound(character,payload);
      if(type!=='ON_DAY_CHANGED')return super.notify(type,payload);
      const rt=this.runtime(character);
      if(!rt)return [];
      const clocks=(rt.module.clocks||[]).filter(x=>x.advancePolicy==='WORLD_TIME_DAYS');
      if(!clocks.length)return super.notify(type,payload);
      const day=Number(payload.day),beforeDay=Number(payload.beforeDay);
      if(!Number.isSafeInteger(day)||!Number.isSafeInteger(beforeDay)||beforeDay<0||day<=beforeDay)return [];
      const key='runtime:world_day_clock';
      const stored=rt.state.flags[key],startDay=rt.state.startSnapshot?.world?.worldClock?.day;
      const baseline=Number.isSafeInteger(stored)?stored:(Number.isSafeInteger(startDay)?startDay:beforeDay);
      if(day<=baseline)return [];
      const campaign=this.campaign(character),previous=clone(campaign.adventureState),previousWorld=clone(campaign.adventureWorldChanges);
      const rows=[];
      try{
        for(const clock of clocks){
          const out=await rt.advanceClockAndProcess(clock.id,day-baseline,{source:'host',worldClock:{day}});
          rows.push(...out.eventResults);
        }
        rows.push(...await rt.processEvent({type,...payload},{source:'host'}));
        rt.state.flags[key]=day;
        rt.persist();
        if(typeof this.saveCharacter!=='function')throw new Error('ADVENTURE_CLOCK_SAVE_UNAVAILABLE');
        const receipt=await this.saveCharacter(character);
        if(!receipt||receipt.ok!==true||receipt.blocked===true)throw new Error('ADVENTURE_CLOCK_SAVE_FAILED');
        return rows;
      }catch(error){
        campaign.adventureState=previous;
        if(previousWorld==null)delete campaign.adventureWorldChanges;
        else campaign.adventureWorldChanges=previousWorld;
        throw error;
      }
    };
    return this.enqueueAdventureMutation(run);
  }
  // The guided campaign uses the same player-facing adventure selection as
  // standalone modules. Its ledger lives in the same character save transaction.
  start(adventureId,options={}){
    const character=this.character();
    const run=async()=>{
      if(!character||this.character()!==character)throw new Error('ADVENTURE_CHARACTER_CHANGED');
      const missions=[
        ['hope_reborn_angels_share','hr_mission_angels_share_complete'],
        ['hope_reborn_real_estate_rumble','hr_mission_real_estate_rumble_complete'],
        ['hope_reborn_welcome_neighborhood','hr_mission_welcome_to_the_neighborhood_complete'],
        ['hope_reborn_devils_cut','hr_mission_devils_cut_complete'],
        ['hope_reborn_hopes_calling','hr_mission_hopes_calling_complete'],
        ['hope_reborn_ripping_ripper','hr_mission_ripping_the_ripper_complete']
      ];
      const spine='hope_reborn_campaign',key='hopeRebornContinuityV1';
      const campaign=this.campaign(character),current=campaign.adventureState;
      const existing=campaign[key];
      const guided=existing?.status==='ACTIVE'||adventureId===spine;
      if(!guided)return this._startAuditedAdventure(adventureId,options);
      if(typeof this.saveCharacter!=='function')throw new Error('HOPE_REBORN_SAVE_REQUIRED');
      const previous=clone(existing);
      let ledger=clone(existing);
      let nextOptions=options;
      if(!ledger||ledger.status!=='ACTIVE'){
        if(adventureId!==spine)return this._startAuditedAdventure(adventureId,options);
        ledger={version:1,status:'ACTIVE',currentIndex:-1,completed:[]};
      }else{
        const i=ledger.currentIndex;
        if(ledger.version!==1||!Number.isInteger(i)||i< -1||i>=missions.length||!Array.isArray(ledger.completed)||ledger.completed.length!==Math.max(0,i)||ledger.completed.some((row,index)=>row.moduleId!==missions[index][0]||row.handoff!==missions[index][1]||row.state?.status!=='COMPLETED'||row.state?.adventureId!==row.moduleId||row.state?.flags?.[row.handoff]!==true))throw new Error('HOPE_REBORN_LEDGER_INVALID');
        if(i===-1){
          if(current?.adventureId!==spine||adventureId!==missions[0][0])throw new Error('HOPE_REBORN_EXPECTED_FIRST_MISSION');
        }else{
          const [moduleId,handoff]=missions[i];
          const expected=i===missions.length-1?spine:missions[i+1][0];
          if(adventureId!==expected)throw new Error('HOPE_REBORN_EXPECTED_NEXT_MISSION:'+expected);
          if(current?.adventureId!==moduleId||current.status!=='COMPLETED'||current.flags?.[handoff]!==true)throw new Error('HOPE_REBORN_MISSION_NOT_COMPLETE:'+moduleId);
          ledger.completed.push({moduleId,handoff,state:clone(current)});
        }
        ledger.currentIndex=i+1;
        const handoffFlags=Object.fromEntries(ledger.completed.map(row=>[row.handoff,true]));
        nextOptions={...options,flags:{...options.flags,...handoffFlags}};
        if(ledger.currentIndex===missions.length){
          ledger.status='COMPLETED';
          nextOptions={...nextOptions,flags:{...nextOptions.flags,hr_current_mission:'ripping_the_ripper',hr_campaign_complete:true}};
        }
      }
      campaign[key]=ledger;
      try{return await this._startAuditedAdventure(adventureId,nextOptions)}
      catch(error){
        if(previous==null)delete campaign[key];else campaign[key]=previous;
        throw error;
      }
    };
    return this.enqueueAdventureMutation(run);
  }

  // Consume the matching committed mechanic/world-clock records, not a
  // narrated claim of a round or the initial initiative result.
  async applyAuditedCombatRound(character,payload={}){
    const rt=this.runtime(character);
    if(!rt||rt.state.status!=='ACTIVE'||rt.module.id!=='tales_red_reaping_reaper'||rt.state.currentLocationId!=='rtr_virtex_transmitter'||rt.state.flags.rtr_first_operation_complete===true)return [];
    const campaign=this.campaign(character),audit=character.combatState?.lastResolution,projection=campaign.lastWorldTimeProjection;
    const id=audit?.requestId,seconds=Number(projection?.after?.elapsedSeconds),before=Number(projection?.before?.elapsedSeconds);
    if(typeof id!=='string'||!id||payload.requestId!==id||audit.mechanic!=='combat'||audit.action!=='advance_turn'||projection?.originRequestId!==id||!Number.isSafeInteger(seconds)||!Number.isSafeInteger(before)||seconds-before!==3||Number(projection.secondsAdvanced)!==3)return [];
    const key='runtime:last_combat_round_seconds';
    if(Number(rt.state.flags[key]??-1)>=seconds)return [];
    const previous=clone(campaign.adventureState),previousWorld=clone(campaign.adventureWorldChanges);
    try{
      const out=await rt.advanceClockAndProcess('rtr_clock_broadcast',1,{source:'host',roundReceipt:id});
      rt.state.flags[key]=seconds;
      rt.persist();
      if(typeof this.saveCharacter!=='function')throw new Error('ADVENTURE_ROUND_SAVE_UNAVAILABLE');
      const receipt=await this.saveCharacter(character);
      if(receipt?.ok!==true||receipt.blocked===true)throw new Error('ADVENTURE_ROUND_SAVE_FAILED');
      return out.eventResults;
    }catch(error){
      campaign.adventureState=previous;
      if(previousWorld==null)delete campaign.adventureWorldChanges;else campaign.adventureWorldChanges=previousWorld;
      throw error;
    }
  }

  enqueueAdventureMutation(run){
    const pending=(this.adventureMutationQueue||Promise.resolve()).then(run);
    this.adventureMutationQueue=pending.catch(()=>{});
    return pending;
  }

  // The legacy completion button is a recording action, not authority to win
  // a mission. Explicit authored completion and failure conditions still apply.
  completeActiveAdventure(outcome={}){
    const character=this.character();
    return this.enqueueAdventureMutation(async()=>{
      if(!character||this.character()!==character)throw new Error('ADVENTURE_CHARACTER_CHANGED');
      const campaign=this.campaign(character),rt=this.runtime(character);
      if(!rt)throw new Error('NO_ACTIVE_ADVENTURE');
      const state=rt.state,module=rt.module;
      if(outcome.moduleId&&outcome.moduleId!==module.id)throw new Error('ADVENTURE_OUTCOME_ID_MISMATCH');
      const complete=module.completionConditions??module.completion?.successConditions??[];
      const fail=module.failureConditions??module.completion?.failureConditions??[];
      if(state.status==='FAILED'||(fail.length&&rt.conditionEngine.all(fail,state,{})))throw new Error('ADVENTURE_ALREADY_FAILED');
      if(complete.length&&!rt.conditionEngine.all(complete,state,{}))throw new Error('ADVENTURE_COMPLETION_CONDITIONS_NOT_MET');
      if(!complete.length&&module.id!=='cyberpunk_sandbox'&&module.format!=="braseiro.adventure/v1"&&state.status!=='COMPLETED')throw new Error('ADVENTURE_COMPLETION_NOT_AUTHORED');
      if(typeof this.saveCharacter!=='function')throw new Error('COMPLETE_ADVENTURE_SAVE_REQUIRED');
      const before=Object.fromEntries(['adventureState','continuityLegacy','braseiroLegacy','worldState'].map(k=>[k,clone(campaign[k])]));
      const charBefore=clone(character.continuityLegacy);
      const charId=character.characterId||character.id||'char_unknown';
      const cachedBefore=clone(this.continuity.legacyByCharacterId.get(charId));
      const legacyBefore=this.continuity.extractLegacyFromCharacter(character,campaign);
      // Repeat completion of the same already-recorded adventure must not add
      // deeds twice. A reopened character obtains the same durable ledger.
      if(state.status==='COMPLETED'&&state.completedAt&&legacyBefore.completedAdventures.includes(module.id))return legacyBefore;
      try{
        return await super.completeActiveAdventure({...outcome,moduleId:module.id});
      }catch(error){
        for(const [k,value] of Object.entries(before)){
          if(value==null)delete campaign[k];else campaign[k]=value;
        }
        if(charBefore==null)delete character.continuityLegacy;else character.continuityLegacy=charBefore;
        if(cachedBefore==null)this.continuity.legacyByCharacterId.delete(charId);
        else this.continuity.legacyByCharacterId.set(charId,cachedBefore);
        throw error;
      }
    });
  }

  // END CPRED AUDITED WORLD CLOCK BRIDGE

  runtime(c=this.character()){
    const raw=this.persistedState(c);if(!raw?.adventureId||!this.registry.has(raw.adventureId))return null;
    const module=this.registry.get(raw.adventureId),state=migrateAdventureState(raw,module);
    return new AdventureRuntime(module,{state,persistence:this.persistence(c),mapAdapter:this.mapAdapter(c),worldAdapter:this.worldAdapter(c),rulesAdapter:this.rulesAdapter,validator:this.registry.validator});
  }

  // Start preserving v2 AdventureEngine instance and strict atomic rollback on Atlas or save failure (including host storage rollback)
  async _startAuditedAdventure(adventureId,{mode=null,locationId=null,sceneId=null,flags={}}={}){
    const c=this.character();if(!c)throw new Error('Personagem/campanha não carregado');
    if(!this.registry.has(adventureId))throw new Error('AdventureModule não registrado: '+adventureId);
    const campaign=this.campaign(c);
    const previousAdventureState = campaign ? clone(campaign.adventureState) : null;
    const previousWorldPosition = clone(c.worldPosition);
    const previousContinuity = clone(c.continuityLegacy);
    let hostPositionMoved = false;

    let stagedState = null;
    const stagingPersistence = new AdventurePersistence({
      readState: () => this.persistedState(c),
      writeState: state => { stagedState = clone(state); }
    });
    const engine=new AdventureEngine({
      registry:this.registry,validator:this.registry.validator,mapAdapter:this.mapAdapter(c),
      worldAdapter:this.worldAdapter(c),rulesAdapter:this.rulesAdapter,
      persistenceFactory:()=>stagingPersistence
    });
    const campaignId=c.campaignState?.session?.campaignId||c.campaignState?.campaignId||null;
    const state=await engine.start(adventureId,{mode,campaignId,locationId,sceneId,flags,worldSnapshot:this.worldSnapshot(c)});
    
    if([StartMode.OFFICIAL_ADVENTURE,StartMode.GUIDED_CAMPAIGN,StartMode.SOLO,StartMode.TAVERN_START].includes(state.startMode)&&state.currentLocationId){
      const posOut = await this.positionAtModuleLocation(adventureId,state.currentLocationId);
      if(!posOut || posOut.ok !== true || posOut.resolved !== true || posOut.blocked === true){
        await this.rollbackPersistedPosition(c, previousWorldPosition);
        throw new Error('START_LOCATION_POSITION_FAILED: ' + (posOut?.reason || 'unresolved'));
      }
      hostPositionMoved = true;
    }
    const targetState = stagedState || clone(state);
    if(campaign) campaign.adventureState = targetState;
    if(this.continuity) this.continuity.applyLegacyToNextAdventure(c, campaign);
    if(typeof this.saveCharacter === 'function'){
      try{
        const saveRes = await this.saveCharacter(c);
        const saveAccepted = Boolean(saveRes && typeof saveRes === 'object' && saveRes.ok === true && saveRes.blocked !== true);
        if(!saveAccepted){
          throw new Error('START_SAVE_CHARACTER_FAILED: ' + (saveRes?.error || saveRes?.reason || 'save rejected or ambiguous receipt'));
        }
      }catch(err){
        if(campaign){
          if(previousAdventureState != null) campaign.adventureState = previousAdventureState;
          else delete campaign.adventureState;
        }
        if(previousContinuity != null) c.continuityLegacy = previousContinuity;
        else delete c.continuityLegacy;
        if(hostPositionMoved){
          await this.rollbackPersistedPosition(c, previousWorldPosition);
        }else if(previousWorldPosition != null){
          c.worldPosition = previousWorldPosition;
        }else{
          delete c.worldPosition;
        }
        throw err;
      }
    }
    this.hostEvents?.seedClock?.();
    return state;
  }
}
