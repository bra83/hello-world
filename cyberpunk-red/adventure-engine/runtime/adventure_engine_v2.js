import * as Core from './adventure_engine.js';

export {
  ADVENTURE_SCHEMA_VERSION,ADVENTURE_STATE_VERSION,AdventureStatus,StartMode,TriggerType,ConsequenceType,
  AdventureError,AdventurePersistence,AdventureConditionEngine,AdventureClockManager,AdventureConsequenceEngine,
  AdventureTriggerEngine,AdventureAiContextBuilder,createAdventureState,migrateAdventureState
} from './adventure_engine.js';

const list=value=>Array.isArray(value)?value:[];
const clone=value=>value==null?value:JSON.parse(JSON.stringify(value));
const norm=value=>String(value??'').trim();
const eventType=value=>{
 const t=norm(value).toUpperCase();
 return ({CHOICE:'ON_PLAYER_CHOICE',PLAYER_CHOICE:'ON_PLAYER_CHOICE',PLAYER_ACTION:'ON_PLAYER_ACTION',RULES_RESULT:'RULE_RESULT',RULES_RESOLUTION:'RULE_RESULT'})[t]||t;
};
const explicitTypes=new Set(['ON_PLAYER_CHOICE','ON_PLAYER_ACTION','RULE_RESULT','DISCOVERY','SCENE_RESOLUTION','RESOLUTION','AUTHORED_EVENT','STATE']);
function normalizedEvent(ev){
 const source=typeof ev.trigger==='string'?{type:ev.trigger}:ev.trigger||{};
 return {...ev,
   trigger:{...source,type:eventType(source.type||ev.triggerType||ev.type||'AUTHORED_EVENT')},
   prerequisites:[...list(ev.prerequisites),...list(ev.conditions),...list(ev.triggerConditions)],
   locationRestrictions:list(ev.locationRestrictions).length?ev.locationRestrictions:(ev.locationId?[ev.locationId]:[]),
   repeatPolicy:ev.repeatPolicy||(ev.repeatable===true||ev.once===false?'REPEATABLE':'ONCE')
 };
}

export class AdventureValidator extends Core.AdventureValidator {
  validateModule(module){
    const result=super.validateModule(module);
    result.errors=result.errors.filter(error=>!/^rewards\[\d+\] missing id$/.test(error));
    result.ok=result.errors.length===0;
    return result;
  }
}

export class AdventureRegistry extends Core.AdventureRegistry {
  constructor({validator=new AdventureValidator()}={}){super({validator})}
}

export class AdventureRuntime extends Core.AdventureRuntime {
  constructor(module,options={}){super(module,{...options,validator:options.validator||new AdventureValidator()});this.inFlightEvents=new WeakMap()}

  async resolveRuleActions(actions,{event=null,context={}}={}){
    this.requireState();
    const results=[];
    for(const action of list(actions)){
      const actionId=norm(action?.id)||this.nextOperationKey('rule');
      let row;
      if(!this.rulesAdapter?.resolve){
        row={ok:false,resolved:false,blocked:true,reason:'RULES_ADAPTER_UNAVAILABLE'};
      }else{
        try{
          row=await this.rulesAdapter.resolve({...clone(action),id:actionId},
            {adventureState:clone(this.state),module:this.module,event,context});
        }catch(_){
          row={ok:false,resolved:false,blocked:true,reason:'RULES_ADAPTER_ERROR'};
        }
      }
      const accepted=row?.ok===true&&row?.resolved===true&&row?.blocked!==true;
      if(!accepted)row={...(row&&typeof row==='object'?clone(row):{}),
        ok:false,resolved:false,blocked:true,
        reason:row?.reason||'RULES_RESULT_NOT_EXPLICITLY_RESOLVED'};
      results.push(row);
      if(accepted)this.state.ruleResults.push({...clone(row),resolvedAt:new Date().toISOString()});
      else this.state.pendingRuleActions.push({...clone(row),action:{...clone(action),id:actionId},
        queuedAt:new Date().toISOString()});
    }
    this.state.ruleResults=this.state.ruleResults.slice(-100);
    this.state.pendingRuleActions=this.state.pendingRuleActions.slice(-100);
    this.persist();
    return results;
  }

  matchingEvents(event,context={}){
    const incoming={...event,type:eventType(event?.type)};
    const explicitId=norm(incoming.eventId);
    const candidates=list(this.module.events).map(normalizedEvent).filter(ev=>{
      if(explicitId&&ev.id!==explicitId)return false;
      if(ev.trigger.type==='CLOCK_MAX'){
        const clock=this.state.activeClockStates?.[incoming.clockId];
        if(!clock||Number(clock.current)<Number(clock.max)||Number(incoming.threshold)!==Number(clock.max))return false;
      }
      // A broad player action/choice cannot select every authored branch.
      if(!ev.trigger.target&&(explicitTypes.has(ev.trigger.type)||ev.trigger.type.startsWith('PLAYER_')||ev.trigger.type==='AUTHORIZED_DISCOVERY')&&!explicitId)return false;
      // Initiative is not a combat outcome, even when the native host resolved the roll.
      if(ev.trigger.type==='RULE_RESULT'&&norm(incoming.ruleResult?.outcome).toUpperCase()==='COMBAT_READY')return false;
      // Legacy rule-result beats without their own resolver need explicit successful host evidence.
      if(ev.trigger.type==='RULE_RESULT'&&!list(ev.ruleActions).length){
        const r=incoming.ruleResult;
        if(context.source!=='host'||r?.ok!==true||r?.resolved!==true||r?.blocked===true||r?.passed===false||r?.success===false)return false;
      }
      return true;
    });
    return this.triggerEngine.matching({...this.module,events:candidates},incoming,this.state,context).filter(ev=>{
      if(list(ev.locationRestrictions).length&&!ev.locationRestrictions.includes(this.state.currentLocationId))return false;
      if(list(ev.timeRestrictions).length){
        const clock=context.worldClock||context.clock||{};
        const hour=Number(clock.hour??context.hour);
        const ok=ev.timeRestrictions.some(rule=>{
          if(typeof rule==='number')return hour===rule;
          if(!rule||typeof rule!=='object')return true;
          const from=Number(rule.fromHour??0),to=Number(rule.toHour??24);
          return Number.isFinite(hour)&&hour>=from&&hour<to;
        });
        if(!ok)return false;
      }
      return true;
    });
  }

  // Only authored, successfully applied event flags may auto-close a gated objective.
  // Unrelated narrative proposals or raw incoming flag names are not sufficient.
  async reconcileEventObjectives(applied,context={}){
    if(context.source==='ai-intent')return;
    const changed=new Set(list(applied).filter(c=>norm(c.type).toUpperCase()==='SET_FLAG').map(c=>c.target));
    if(!changed.size)return;
    const mentionsChanged=c=>{
      if(Array.isArray(c))return c.some(mentionsChanged);
      if(!c||typeof c!=='object')return false;
      const type=norm(c.type).toUpperCase();
      if(type==='FLAG'||type==='FLAG_EQUALS')return changed.has(c.key||c.target);
      if(type==='ALL'||type==='ANY')return list(c.conditions).some(mentionsChanged);
      return false;
    };
    for(const o of [...list(this.module.objectives),...list(this.module.quests)]){
      if(this.state.completedObjectiveIds.includes(o.id)||this.state.failedObjectiveIds.includes(o.id))continue;
      if(!this.conditionEngine.all(o.prerequisites,this.state,context))continue;
      const success=list(o.successConditions),failure=list(o.failureConditions);
      if(failure.length&&this.conditionEngine.all(failure,this.state,context)){
        if(mentionsChanged(failure))await this.failObjective(o.id,context);
        continue;
      }
      if(success.length&&mentionsChanged(success)&&this.conditionEngine.all(success,this.state,context)){
        await this.completeObjective(o.id,context);
      }
    }
  }

  async processEvent(event,context={}){
    this.requireState();this.state.lastEventAt=new Date().toISOString();
    const state=this.state;
    let inFlight=this.inFlightEvents.get(state);
    if(!inFlight){inFlight=new Set();this.inFlightEvents.set(state,inFlight)}
    const matched=this.matchingEvents(event,context),results=[];
    for(const ev of matched){
      const policy=norm(ev.repeatPolicy||'ONCE').toUpperCase(),already=this.state.triggeredEventIds.includes(ev.id);
      // Earlier events in the same batch may have invalidated later prerequisites.
      if(!this.conditionEngine.all(ev.prerequisites,this.state,{...context,event}))continue;
      const once=policy==='ONCE'||policy==='UNTIL_SUCCESS';
      if(once&&(already||inFlight.has(ev.id)))continue;
      if(once)inFlight.add(ev.id);
      try{
      const ruleResults=await this.resolveRuleActions(ev.ruleActions,{event:ev,context:{...context,event}});
      const requiredBlocked=ruleResults.some((r,index)=>list(ev.ruleActions)[index]?.required!==false&&(r?.ok!==true||r?.resolved!==true||r?.blocked===true||r?.passed===false||r?.success===false||(eventType(ev.trigger?.type||event?.type)==='RULE_RESULT'&&norm(r?.outcome).toUpperCase()==='COMBAT_READY')));
      if(requiredBlocked){results.push({eventId:ev.id,repeatPolicy:policy,ruleActions:clone(ev.ruleActions||[]),ruleResults,blockedByRules:true,applied:[],events:[]});this.persist();continue}
      // A different branch may have completed while the resolver was awaiting a result.
      if(this.state!==state||!this.conditionEngine.all(ev.prerequisites,this.state,{...context,event}))continue;
      const key=policy==='REPEATABLE'?this.nextOperationKey('event:'+ev.id):'event:'+ev.id;
      const out=this.applyConsequences(ev.consequences,{sourceId:'event:'+ev.id,idempotencyPrefix:key,context:{...context,event,ruleResults}});
      if((policy==='ONCE'||policy==='UNTIL_SUCCESS')&&!this.state.triggeredEventIds.includes(ev.id))this.state.triggeredEventIds.push(ev.id);
      results.push({eventId:ev.id,repeatPolicy:policy,ruleActions:clone(ev.ruleActions||[]),ruleResults,blockedByRules:false,...out});
      await this.reconcileEventObjectives(out.applied,{...context,parentEventId:ev.id});
      for(const chained of out.events)await this.processEvent(chained,{...context,parentEventId:ev.id});
      }finally{if(once)inFlight.delete(ev.id)}
    }
    this.evaluateCompletion(context);return results;
  }

  async advanceClockAndProcess(id,amount=1,context={}){
    const out=this.advanceClock(id,amount,context),eventResults=[];
    for(const event of out.events)eventResults.push(...await this.processEvent(event,context));
    this.evaluateCompletion(context);
    return {...out,eventResults};
  }

  objective(id){return [...list(this.module.objectives),...list(this.module.quests)].find(row=>row.id===id)||null}

  async completeObjective(id,context={}){
    const objective=this.objective(id);if(!objective)throw new Core.AdventureError('OBJECTIVE_NOT_FOUND','Unknown objective '+id);
    this.requireState();
    if(this.state.failedObjectiveIds.includes(id))return {applied:[],events:[],blocked:true,reason:'OBJECTIVE_ALREADY_FAILED'};
    if(list(objective.successConditions).length&&!this.conditionEngine.all(objective.successConditions,this.state,context))return {applied:[],events:[],blocked:true,reason:'SUCCESS_CONDITIONS_NOT_MET'};
    const primary=this.applyConsequences([{type:'COMPLETE_OBJECTIVE',target:id}],{sourceId:'objective:'+id,idempotencyPrefix:'objective-complete:'+id,context});
    const follow=this.applyConsequences(objective.consequencesSuccess,{sourceId:'objective:'+id+':success',idempotencyPrefix:'objective-success:'+id,context});
    const events=[...primary.events,...follow.events];for(const e of events)await this.processEvent(e,context);this.evaluateCompletion(context);
    return {applied:[...primary.applied,...follow.applied],events,blocked:false};
  }

  async failObjective(id,context={}){
    const objective=this.objective(id);if(!objective)throw new Core.AdventureError('OBJECTIVE_NOT_FOUND','Unknown objective '+id);
    this.requireState();
    if(this.state.completedObjectiveIds.includes(id))return {applied:[],events:[],blocked:true,reason:'OBJECTIVE_ALREADY_COMPLETED'};
    if(list(objective.failureConditions).length&&!this.conditionEngine.all(objective.failureConditions,this.state,context))return {applied:[],events:[],blocked:true,reason:'FAILURE_CONDITIONS_NOT_MET'};
    const primary=this.applyConsequences([{type:'FAIL_OBJECTIVE',target:id}],{sourceId:'objective:'+id,idempotencyPrefix:'objective-fail:'+id,context});
    const follow=this.applyConsequences(objective.consequencesFailure,{sourceId:'objective:'+id+':failure',idempotencyPrefix:'objective-failure:'+id,context});
    const events=[...primary.events,...follow.events];for(const e of events)await this.processEvent(e,context);this.evaluateCompletion(context);
    return {applied:[...primary.applied,...follow.applied],events,blocked:false};
  }
}

export class AdventureEngine extends Core.AdventureEngine {
  runtimeFor(adventureId,{state=null,persistence=null}={}){
    const module=this.registry.get(adventureId);if(!module)throw new Core.AdventureError('ADVENTURE_NOT_FOUND','Unknown adventure '+adventureId);
    const store=persistence||this.persistenceFactory?.(adventureId)||new Core.AdventurePersistence();
    return new AdventureRuntime(module,{state,persistence:store,validator:this.validator,worldAdapter:this.worldAdapter,mapAdapter:this.mapAdapter,rulesAdapter:this.rulesAdapter,rng:this.rng});
  }
}