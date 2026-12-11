import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {AdventureRuntime,AdventurePersistence,migrateAdventureState} from '../runtime/adventure_engine_v2.js';
const index=JSON.parse(fs.readFileSync(new URL('../modules/index.json',import.meta.url)));
const modules=index.modules.map(e=>JSON.parse(fs.readFileSync(new URL('../modules/'+e.path,import.meta.url))));
const rng={random:()=>0,int:()=>0};
const get=id=>modules.find(m=>m.id===id);
test('all 18 adventure modules start and recover their runtime snapshot without narrative or RAG',async()=>{
 for(const m of modules){
  let stored=null;
  const persistence=new AdventurePersistence({readState:()=>stored,writeState:s=>{stored=JSON.parse(JSON.stringify(s))}});
  const rt=new AdventureRuntime(m,{rng,persistence});
  await rt.start({mode:'OFFICIAL_ADVENTURE',campaignId:'audit-'+m.id});
  const snapshot=rt.snapshot();
  const reopened=new AdventureRuntime(m,{rng,persistence,state:migrateAdventureState(stored,m)});
  assert.equal(reopened.state.adventureId,m.id);
  assert.equal(reopened.state.currentLocationId,snapshot.currentLocationId);
  assert.equal(reopened.state.currentSceneId,snapshot.currentSceneId);
  assert.deepEqual(reopened.state.flags,snapshot.flags);
  assert.deepEqual(reopened.state.triggeredEventIds,snapshot.triggeredEventIds);
 }
});
test('all authored ADD_HISTORY consequences execute and survive reload, without duplicate entries',async()=>{
 let count=0;
 for(const m of modules){
  const rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
  for(const ev of m.events||[])for(const [i,c] of (ev.consequences||[]).entries()){
   if(c.type!=='ADD_HISTORY')continue;
   const key='audit:'+ev.id+':'+i,before=rt.state.history.length;
   assert.equal(rt.applyConsequences([c],{sourceId:key,idempotencyPrefix:key}).applied.length,1);
   assert.equal(rt.state.history.length,before+1);
   const reopened=new AdventureRuntime(m,{rng,state:JSON.parse(JSON.stringify(rt.snapshot()))});
   assert.equal(reopened.applyConsequences([c],{sourceId:key,idempotencyPrefix:key}).applied.length,0);
   assert.equal(reopened.state.history.length,before+1);count++;
  }
 }
 assert.equal(count,33);
});
test('legacy event formats respect authored conditions, location and explicit player branch',async()=>{
 const m=get('tales_red_reaping_reaper'),rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 assert.equal((await rt.processEvent({type:'PLAYER_CHOICE'})).length,0);
 await rt.enterLocation('rtr_forlorn_hope');
 const result=await rt.processEvent({type:'PLAYER_CHOICE',eventId:'rtr_event_accept_job'},{source:'host'});
 assert.equal(result.length,1);assert.equal(rt.state.flags.rtr_job_accepted,true);
 assert.equal((await rt.processEvent({type:'PLAYER_CHOICE',eventId:'rtr_event_accept_job'},{source:'host'})).length,0);
 const sv=new AdventureRuntime(get('tales_red_staying_vigilant'),{rng});await sv.start({mode:'OFFICIAL_ADVENTURE'});
 const denied=await sv.processEvent({type:'AUTHORED_EVENT',eventId:'sv_event_choose_tent_city'},{source:'host'});
 assert.equal(denied.length,0);
 assert.equal((await sv.processEvent({type:'AUTHORED_EVENT',eventId:'sv_event_accept_job'},{source:'host'})).length,1);
 assert.equal((await sv.processEvent({type:'AUTHORED_EVENT',eventId:'sv_event_choose_tent_city'},{source:'host'})).length,1);
 assert.equal(sv.state.flags.sv_route_tent_city,true);assert.notEqual(sv.state.flags.sv_route_alley,true);
});
test('unqualified rule-result cannot advance an authored objective without host result',async()=>{
 const m=get('tales_red_reaping_reaper'),rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 rt.state.flags.rtr_scanner_acquired=true;await rt.enterLocation('rtr_virtex_transmitter');
 const event={type:'RULES_RESULT',eventId:'rtr_event_stop_broadcast'};
 assert.equal((await rt.processEvent(event,{source:'host'})).length,0);
 assert.equal((await rt.processEvent({...event,ruleResult:{ok:true,resolved:true,passed:false}},{source:'host'})).length,0);
 assert.equal((await rt.processEvent({...event,ruleResult:{ok:true,resolved:true,passed:true}},{source:'host'})).length,1);
 assert.equal(rt.state.flags.rtr_broadcast_stopped,true);
});


test('concurrent one-shot event resolves a rule once and allows retry after blocked resolution',async()=>{
 const m=get('tales_red_reaping_reaper');
 let calls=0, release, shouldPass=false;
 const rt=new AdventureRuntime(m,{rng,rulesAdapter:{resolve:async()=>{
  calls++;
  await new Promise(resolve=>{release=resolve});
  return {ok:true,resolved:true,passed:shouldPass};
 }}});
 await rt.start({mode:'OFFICIAL_ADVENTURE'});
 const ev={id:'audit_concurrent',repeatPolicy:'ONCE',prerequisites:[],
  ruleActions:[{id:'audit_rule',type:'SKILL_CHECK'}],
  consequences:[{type:'SET_FLAG',target:'audit_concurrent_pass',value:true}]};
 rt.matchingEvents=()=>[ev];
 const first=rt.processEvent({type:'AUTHORED_EVENT',eventId:ev.id});
 const duplicate=await rt.processEvent({type:'AUTHORED_EVENT',eventId:ev.id});
 assert.equal(calls,1);assert.deepEqual(duplicate,[]);
 release();
 assert.equal((await first)[0].blockedByRules,true);
 assert.equal(rt.state.triggeredEventIds.includes(ev.id),false);
 shouldPass=true;
 const retry=rt.processEvent({type:'AUTHORED_EVENT',eventId:ev.id});
 assert.equal(calls,2);release();
 assert.equal((await retry)[0].blockedByRules,false);
 assert.equal(rt.state.flags.audit_concurrent_pass,true);
 assert.equal(rt.state.triggeredEventIds.filter(id=>id===ev.id).length,1);
 assert.deepEqual(await rt.processEvent({type:'AUTHORED_EVENT',eventId:ev.id}),[]);
 assert.equal(calls,2);
});


test('terminal objective commands cannot grant opposite outcomes after save and reload',async()=>{
 const m=get('red_chrome_cargo'),id='rcc_obj_recover_cargo';
 const failed=new AdventureRuntime(m,{rng});await failed.start({mode:'OFFICIAL_ADVENTURE'});
 assert.equal((await failed.failObjective(id)).blocked,false);
 const restoredFailure=new AdventureRuntime(m,{rng,state:failed.snapshot()});
 restoredFailure.state.flags.rcc_cargo_delivered=true;
 const before=restoredFailure.snapshot();
 assert.equal((await restoredFailure.completeObjective(id)).reason,'OBJECTIVE_ALREADY_FAILED');
 assert.deepEqual(restoredFailure.snapshot(),before);
 assert.notEqual(restoredFailure.state.flags.rcc_paid,true);
 const success=new AdventureRuntime(m,{rng});await success.start({mode:'OFFICIAL_ADVENTURE'});
 success.state.flags.rcc_cargo_delivered=true;
 assert.equal((await success.completeObjective(id)).blocked,false);
 assert.equal(success.state.flags.rcc_paid,true);
 const restoredSuccess=new AdventureRuntime(m,{rng,state:success.snapshot()});
 const beforeFail=restoredSuccess.snapshot();
 assert.equal((await restoredSuccess.failObjective(id)).reason,'OBJECTIVE_ALREADY_COMPLETED');
 assert.deepEqual(restoredSuccess.snapshot(),beforeFail);
});


test('direct and AI consequences cannot reverse or emit repeated objective outcomes',async()=>{
 const m=get('red_chrome_cargo'),id='rcc_obj_recover_cargo';
 const rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 rt.state.flags.rcc_cargo_delivered=true;
 const done={type:'COMPLETE_OBJECTIVE',target:id},fail={type:'FAIL_OBJECTIVE',target:id};
 const proposal=rt.validateAiIntent({proposedConsequences:[done,fail]});
 assert.deepEqual(proposal.accepted,[done]);
 assert.equal(proposal.rejected[0].reason,'CONFLICTING_OBJECTIVE_OUTCOMES');
 const first=rt.applyConsequences([done],{sourceId:'authored:first'});
 assert.equal(first.applied.length,1);
 assert.equal(first.events.length,1);
 const restored=new AdventureRuntime(m,{rng,state:rt.snapshot()});
 const before=restored.snapshot();
 for(const [i,c] of [done,fail].entries()){
  const out=restored.applyConsequences([c],{sourceId:'authored:other:'+i});
  assert.deepEqual(out,{applied:[],events:[]});
 }
 const ai=restored.acceptAiIntent({proposedConsequences:[fail]},{sourceId:'ai:opposite'});
 assert.equal(ai.rejected[0].reason,'OBJECTIVE_ALREADY_COMPLETED');
 assert.deepEqual(ai.applied,[]);
 assert.deepEqual(restored.state.completedObjectiveIds,before.completedObjectiveIds);
 assert.deepEqual(restored.state.failedObjectiveIds,before.failedObjectiveIds);
 assert.deepEqual(restored.state.campaignConsequences,before.campaignConsequences);
 const failure=new AdventureRuntime(m,{rng});await failure.start({mode:'OFFICIAL_ADVENTURE'});
 assert.equal(failure.applyConsequences([fail],{sourceId:'authored:failure'}).events.length,1);
 failure.state.flags.rcc_cargo_delivered=true;
 assert.deepEqual(failure.applyConsequences([done],{sourceId:'authored:opposite'}),{applied:[],events:[]});
 assert.equal(failure.validateAiIntent({proposedConsequences:[done]}).rejected[0].reason,'OBJECTIVE_ALREADY_FAILED');
});


test('four authored alternate endings remain mutually exclusive after restore and concurrent choices',async()=>{
 const cases=[
  {id:'tales_red_agents_of_desire',location:'aod_kodai_conapt',flags:{aod_agent_recovered:true},type:'ON_PLAYER_CHOICE',endings:['aod_event_till_death','aod_event_charade','aod_event_broken_masquerade'],done:'aod_resolution_complete'},
  {id:'tales_red_one_red_night',flags:{orn_red_knight_identity_known:true},type:'PLAYER_CHOICE',endings:['orn_event_out_in_light','orn_event_bury_past'],done:'orn_resolution_complete'},
  {id:'tales_red_stitch_to_wear',location:'stw_denouement',flags:{stw_suits_recovered:true},type:'CHOICE',endings:['stw_event_return_suits','stw_event_sell_suits'],done:'stw_resolution_complete'},
  {id:'hope_reborn_devils_cut',location:'tdc_forlorn_hope',flags:{tdc_heist_failed:true,tdc_heist_succeeded:true},type:'ON_FLAG',endings:['tdc_event_empty','tdc_event_full'],targets:['tdc_resolve_empty','tdc_resolve_full'],done:'tdc_resolution_reached'}
 ];
 for(const c of cases){
  const event=i=>({type:c.type,eventId:c.endings[i],...(c.targets?{flag:c.targets[i]}:{})});
  const setup=async()=>{
   const rt=new AdventureRuntime(get(c.id),{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
   if(c.location)await rt.enterLocation(c.location);
   Object.assign(rt.state.flags,c.flags);
   return rt;
  };
  for(let i=0;i<c.endings.length;i++){
   const rt=await setup();
   assert.equal((await rt.processEvent(event(i),{source:'host'})).length,1,c.id+': '+c.endings[i]);
   assert.equal(rt.state.flags[c.done],true);
   const reopened=new AdventureRuntime(get(c.id),{rng,state:rt.snapshot()});
   const before=reopened.snapshot();
   for(let k=0;k<c.endings.length;k++)assert.deepEqual(await reopened.processEvent(event(k),{source:'host'}),[]);
   assert.deepEqual(reopened.state.flags,before.flags);
   assert.deepEqual(reopened.state.inventoryChanges,before.inventoryChanges);
   assert.deepEqual(reopened.state.history,before.history);
  }
  const race=await setup();
  const results=await Promise.all(c.endings.map((_,i)=>race.processEvent(event(i),{source:'host'})));
  assert.equal(results.flat().length,1,c.id+': concurrent endings');
  assert.equal(race.state.triggeredEventIds.filter(id=>c.endings.includes(id)).length,1);
 }
});


test('Reaping Reaper, Staying Vigilant, Ripping the Ripper and Bathed in Red reject contradictory resolutions',async()=>{
 const cases=[
  {id:'tales_red_reaping_reaper',location:'rtr_resolution',flags:{rtr_prime_destroyed:true,rtr_prime_escaped:true},events:[{type:'STATE',eventId:'rtr_event_resolve_success'},{type:'STATE',eventId:'rtr_event_resolve_escape'}],done:'rtr_resolution_complete'},
  {id:'tales_red_staying_vigilant',flags:{sv_nomad_camp_reached:true,sv_nat_killed:true,sv_side_friend:true,sv_side_foe:false},events:[{type:'AUTHORED_EVENT',eventId:'sv_event_resolve_nomad_camp'},{type:'AUTHORED_EVENT',eventId:'sv_event_resolve_lowball'}],done:'sv_resolution_complete'},
  {id:'hope_reborn_ripping_ripper',flags:{rr_ripper_dead:true,rr_ripper_resolved:true},events:[{type:'ON_FLAG',flag:'rr_ripper_dead',eventId:'rr_event_early_death'},{type:'ON_FLAG',flag:'rr_ripper_resolved',eventId:'rr_event_hope_home'}],done:'rr_resolution_reached'},
  {id:'tales_red_bathed_in_red',flags:{bir_saved_neither:true},events:[{type:'RESOLUTION',eventId:'bir_event_resolve_jail'},{type:'RESOLUTION',eventId:'bir_event_resolve_prickly'}],done:'bir_resolution_complete'}
 ];
 for(const c of cases){
  const m=get(c.id),rt=new AdventureRuntime(m,{rng});
  await rt.start({mode:'OFFICIAL_ADVENTURE'});
  if(c.location)await rt.enterLocation(c.location);
  Object.assign(rt.state.flags,c.flags);
  assert.equal((await rt.processEvent(c.events[0],{source:'host'})).length,1,c.id);
  assert.equal(rt.state.flags[c.done],true,c.id);
  const reopened=new AdventureRuntime(m,{rng,state:rt.snapshot()});
  const before=reopened.snapshot();
  assert.deepEqual(await reopened.processEvent(c.events[1],{source:'host'}),[],c.id);
  assert.deepEqual(reopened.state.flags,before.flags,c.id);
  assert.deepEqual(reopened.state.history,before.history,c.id);
 }
});
test('Bathed in Red ending requires the corresponding exchange choice',async()=>{
 const rt=new AdventureRuntime(get('tales_red_bathed_in_red'),{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 assert.deepEqual(await rt.processEvent({type:'RESOLUTION',eventId:'bir_event_resolve_jail'},{source:'host'}),[]);
 assert.deepEqual(await rt.processEvent({type:'PLAYER_REFUSES_FALSE_CHOICE',eventId:'bir_event_save_neither'},{source:'host'}),[]);
 rt.state.flags.bir_knight_exchange_started=true;
 assert.equal((await rt.processEvent({type:'PLAYER_REFUSES_FALSE_CHOICE',eventId:'bir_event_save_neither'},{source:'host'})).length,1);
 assert.deepEqual(await rt.processEvent({type:'PLAYER_COORDINATED_SOLUTION',eventId:'bir_event_save_both'},{source:'host'}),[]);
 assert.deepEqual(await rt.processEvent({type:'RESOLUTION',eventId:'bir_event_resolve_home'},{source:'host'}),[]);
 assert.equal((await rt.processEvent({type:'RESOLUTION',eventId:'bir_event_resolve_jail'},{source:'host'})).length,1);
});


test('Reaping Reaper clock max generates its authored consequence once, unless broadcast was stopped',async()=>{
 const m=get('tales_red_reaping_reaper'),clockId='rtr_clock_broadcast';
 const setup=async()=>{
  const rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
  await rt.enterLocation('rtr_virtex_transmitter');return rt;
 };
 const rt=await setup();
 assert.deepEqual(await rt.processEvent({type:'CLOCK_MAX',clockId,threshold:5},{source:'host'}),[]);
 for(let i=0;i<4;i++)await rt.advanceClockAndProcess(clockId);
 assert.notEqual(rt.state.flags.rtr_broadcast_succeeded,true);
 const reopened=new AdventureRuntime(m,{rng,state:rt.snapshot()});
 const max=await reopened.advanceClockAndProcess(clockId);
 assert.equal(max.eventResults.filter(e=>e.eventId==='rtr_event_broadcast_succeeds').length,1);
 assert.equal(reopened.state.flags.rtr_broadcast_succeeded,true);
 assert.equal(reopened.state.flags.rtr_first_operation_complete,true);
 assert.equal(reopened.state.history.filter(x=>x.event==='rtr_final_reinforcement_modifier').length,1);
 await reopened.advanceClockAndProcess(clockId);
 assert.equal(reopened.state.history.filter(x=>x.event==='rtr_final_reinforcement_modifier').length,1);
 const stopped=await setup();stopped.state.flags.rtr_scanner_acquired=true;
 assert.equal((await stopped.processEvent({type:'RULE_RESULT',eventId:'rtr_event_stop_broadcast',ruleResult:{ok:true,resolved:true,passed:true}},{source:'host'})).length,1);
 await stopped.advanceClockAndProcess(clockId,5);
 assert.equal(stopped.state.flags.rtr_broadcast_stopped,true);
 assert.notEqual(stopped.state.flags.rtr_broadcast_succeeded,true);
 assert.equal(stopped.state.history.filter(x=>x.event==='rtr_final_reinforcement_modifier').length,0);
});
test('Stitch to Wear deadline keeps textual consequence across save restore and never duplicates',async()=>{
 const m=get('tales_red_stitch_to_wear'),clockId='stw_clock_delivery_deadline';
 const rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 await rt.advanceClockAndProcess(clockId,2);
 const reopened=new AdventureRuntime(m,{rng,state:rt.snapshot()});
 await reopened.advanceClockAndProcess(clockId,1);
 const deadline=()=>reopened.state.history.filter(x=>x.summary?.includes('Three-day recovery deadline'));
 assert.equal(deadline().length,1);
 await reopened.advanceClockAndProcess(clockId,1);
 assert.equal(deadline().length,1);
});
test('Popcorn Flavored Kibble honors authored nested completion conditions',async()=>{
 const m=get('tales_red_popcorn_kibble'),rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 assert.notEqual(rt.state.status,'COMPLETED');
 rt.state.flags.pfk_resolution_complete=true;
 assert.equal((await rt.completeObjective('pfk_obj_finish_movie_gig')).blocked,false);
 assert.equal(rt.state.flags.pfk_mission_complete,true);
 assert.equal(rt.state.status,'COMPLETED');
});

test('host day pulses persist Stitch deadline once, serialize concurrent delivery and retry rejected saves',async()=>{
 const {CyberpunkAdventureController}=await import('../runtime/cyberpunk_adventure_controller_v2.js');
 const m=get('tales_red_stitch_to_wear'),seed=new AdventureRuntime(m,{rng});
 await seed.start({mode:'OFFICIAL_ADVENTURE'});
 const character={characterId:'audit-pc',campaignState:{adventureState:seed.snapshot()}};
 let reject=false,saves=0;
 const controller=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async()=>{
  saves++;return {ok:!reject};
 }});
 controller.registry.register(m);
 await controller.notify('ON_DAY_CHANGED',{beforeDay:1,day:2});
 assert.equal(character.campaignState.adventureState.activeClockStates.stw_clock_delivery_deadline.current,1);
 reject=true;
 await assert.rejects(controller.notify('ON_DAY_CHANGED',{beforeDay:2,day:3}),/ADVENTURE_CLOCK_SAVE_FAILED/);
 assert.equal(character.campaignState.adventureState.activeClockStates.stw_clock_delivery_deadline.current,1);
 reject=false;
 await Promise.all([controller.notify('ON_DAY_CHANGED',{beforeDay:2,day:4}),controller.notify('ON_DAY_CHANGED',{beforeDay:2,day:4})]);
 const saved=character.campaignState.adventureState;
 assert.equal(saved.activeClockStates.stw_clock_delivery_deadline.current,3);
 assert.equal(saved.flags['runtime:world_day_clock'],4);
 assert.equal(saved.history.filter(x=>x.summary?.includes('Three-day recovery deadline')).length,1);
 const resumed=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async()=>({ok:true})});
 resumed.registry.register(m);
 await resumed.notify('ON_DAY_CHANGED',{beforeDay:2,day:4});
 assert.equal(character.campaignState.adventureState.history.filter(x=>x.summary?.includes('Three-day recovery deadline')).length,1);
 assert.equal(saves,3);
});

test('five legacy Street Stories close persistent adventure status only after their authored resolutions',async()=>{
 const cases=[
  {id:'tales_red_drummer_whale',flags:{dw_fife_sub_reached:true},event:{type:'SCENE_RESOLUTION',eventId:'dw_event_complete_standard'}},
  {id:'tales_red_stitch_to_wear',location:'stw_denouement',flags:{stw_suits_recovered:true},event:{type:'CHOICE',eventId:'stw_event_return_suits'}},
  {id:'tales_red_reaping_reaper',location:'rtr_resolution',flags:{rtr_prime_destroyed:true},event:{type:'STATE',eventId:'rtr_event_resolve_success'}},
  {id:'tales_red_staying_vigilant',flags:{sv_nomad_camp_reached:true,sv_side_friend:true},event:{type:'AUTHORED_EVENT',eventId:'sv_event_resolve_nomad_camp'}},
  {id:'tales_red_one_red_night',flags:{orn_red_knight_identity_known:true},event:{type:'PLAYER_CHOICE',eventId:'orn_event_out_in_light'}}
 ];
 for(const c of cases){
  const m=get(c.id),rt=new AdventureRuntime(m,{rng});
  await rt.start({mode:'OFFICIAL_ADVENTURE'});
  if(c.location)await rt.enterLocation(c.location);
  assert.equal(rt.state.status,'ACTIVE',c.id);
  assert.deepEqual(await rt.processEvent(c.event,{source:'host'}),[],c.id);
  assert.equal(rt.state.status,'ACTIVE',c.id);
  Object.assign(rt.state.flags,c.flags);
  assert.equal((await rt.processEvent(c.event,{source:'host'})).length,1,c.id);
  assert.equal(rt.state.status,'COMPLETED',c.id);
  const restored=new AdventureRuntime(m,{rng,state:rt.snapshot()});
  assert.equal(restored.state.status,'COMPLETED',c.id);
  assert.deepEqual(await restored.processEvent(c.event,{source:'host'}),[],c.id);
 }
});

async function playAuthoredPath(id,steps,verify){
 const {CyberpunkRulesAdapter}=await import('../runtime/cyberpunk_host_adapters.js');
 const m=get(id);let allow=true,stored=null,hostCalls=0;
 const adapter=new CyberpunkRulesAdapter({getCharacter:()=>({characterId:'audit-player'}),bridge:{resolveAdventureRuleAction:async payload=>{
  hostCalls++;return {ok:true,resolved:true,passed:allow,authority:'barbara-host-bridge',outcome:allow?'SUCCESS':'FAILURE',actionId:payload.action.id};
 }}});
 const persistence=new AdventurePersistence({readState:()=>stored,writeState:s=>{stored=JSON.parse(JSON.stringify(s))}});
 let rt=new AdventureRuntime(m,{rng,rulesAdapter:adapter,persistence});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 for(const step of steps){
  if(step.location)await rt.enterLocation(step.location);
  if(step.clock){await rt.advanceClockAndProcess(step.clock,step.amount||1);continue}
  const ev=m.events.find(e=>e.id===step.id);assert.ok(ev,step.id);
  const type=typeof ev.trigger==='string'?ev.trigger:ev.trigger?.type||ev.triggerType||ev.type||'AUTHORED_EVENT';
  const event={type,eventId:step.id,...(step.hostResult?{ruleResult:{ok:true,resolved:true,passed:true,authority:'barbara-host-bridge'}}:{})};
  if(step.denied){assert.deepEqual(await rt.processEvent(event,{source:'host'}),[],step.id);continue}
  if(step.retry){
   allow=false;
   const blocked=await rt.processEvent(event,{source:'host'});
   assert.equal(blocked[0]?.blockedByRules,true,step.id);
   assert.equal(rt.state.triggeredEventIds.includes(step.id),false,step.id);
   allow=true;
  }
  const result=await rt.processEvent(event,{source:'host'});
  assert.equal(result.length,1,step.id);assert.equal(result[0].blockedByRules,false,step.id);
  rt=new AdventureRuntime(m,{rng,rulesAdapter:adapter,persistence,state:migrateAdventureState(stored,m)});
  const repeat=ev.repeatPolicy==='REPEATABLE'||ev.repeatable===true||ev.once===false;
  if(!repeat)assert.equal(rt.state.triggeredEventIds.includes(step.id),true,step.id);
  else assert.equal(rt.state.triggeredEventIds.includes(step.id),false,step.id);
  for(const effect of ev.consequences||[]){
   if(effect.type==='SET_FLAG')assert.deepEqual(rt.state.flags[effect.target],effect.value,step.id+': '+effect.target);
  }
  for(const effect of result[0].applied||[])assert.ok(rt.state.campaignConsequences.some(x=>x.sourceId==='event:'+step.id&&x.type===effect.type&&x.target===(effect.target??null)),step.id+': persisted consequence');
 }
 await verify(rt,hostCalls);
 assert.equal(rt.state.status,'COMPLETED',id);
}
test('Agents of Desire plays all three routes from contract through failed check, recovery and decision with reloads',async()=>{
 for(const [ending,expected] of [['aod_event_till_death','TILL_DEATH_DO_US_PART'],['aod_event_charade','CHARADE_CONTINUES'],['aod_event_broken_masquerade','BROKEN_MASQUERADE']]){
  await playAuthoredPath('tales_red_agents_of_desire',[
   {location:'aod_server_farm',id:'aod_event_recover_agent',denied:true},
   {location:'aod_afterlife',id:'aod_event_accept_job'},
   {location:'aod_kodai_conapt',id:'aod_event_dead_ends_check',retry:true},
   {location:'aod_lune_bleue',id:'aod_event_maurice_check'},
   {location:'aod_server_farm',id:'aod_event_recover_agent'},
   {location:'aod_kodai_conapt',id:ending}
  ],async(rt,calls)=>{
   assert.equal(calls,3);assert.equal(rt.state.flags.aod_resolution,expected);
   assert.equal((await rt.completeObjective('aod_obj_find_ai')).blocked,false);
   assert.equal(rt.state.flags.aod_mission_complete,true);
  });
 }
});
test('Stitch to Wear plays contract, discovery, blockade, recovery, deadline and both final choices',async()=>{
 for(const ending of ['stw_event_return_suits','stw_event_sell_suits']){
  await playAuthoredPath('tales_red_stitch_to_wear',[
   {location:'stw_rambling_rose',id:'stw_event_recover_suits',denied:true},
   {location:'stw_torrell_chiang',id:'stw_event_accept_job'},
   {location:'stw_rc_market',id:'stw_event_meet_mynah'},
   {location:'stw_blockade',id:'stw_event_pass_blockade',hostResult:true},
   {location:'stw_fixie_safehouse',id:'stw_event_meet_fixie'},
   {location:'stw_roseward',id:'stw_event_john_doe_friendly'},
   {location:'stw_rambling_rose',id:'stw_event_recover_suits'},
   {location:'stw_lightning_hq',id:'stw_event_resolve_negotiation'},
   {clock:'stw_clock_delivery_deadline',amount:3},
   {location:'stw_denouement',id:ending}
  ],async rt=>{
   assert.equal(rt.state.history.filter(x=>x.summary?.includes('Three-day recovery deadline')).length,1);
   assert.equal(rt.state.flags.stw_suits_returned,ending==='stw_event_return_suits');
   assert.equal(rt.state.flags.stw_suits_sold,ending==='stw_event_sell_suits');
   assert.equal((await rt.completeObjective('stw_obj_recover_suits')).blocked,false);
  });
 }
});
test('Reaping Reaper plays both broadcast and Prime outcomes across operations without injected progression flags',async()=>{
 for(const stopped of [true,false]){
  await playAuthoredPath('tales_red_reaping_reaper',[
   {location:'rtr_forlorn_hope',id:'rtr_event_accept_job'},
   {location:'rtr_upper_marina_docks',id:'rtr_event_scanner_acquired'},
   ...(stopped?[{location:'rtr_virtex_transmitter',id:'rtr_event_stop_broadcast',hostResult:true}]:[{location:'rtr_virtex_transmitter',id:'rtr_event_collect_scramblers',denied:true},{clock:'rtr_clock_broadcast',amount:5}]),
   {location:'rtr_bits_bolts',id:'rtr_event_collect_scramblers'},
   {location:'rtr_bits_bolts',id:'rtr_event_decline_renzer'},
   {location:'rtr_forlorn_hope',id:'rtr_event_locate_prime_alternate'},
   {location:'rtr_mindnutz',id:'rtr_event_start_final'},
   {location:'rtr_mindnutz',id:stopped?'rtr_event_prime_destroyed':'rtr_event_prime_escaped',hostResult:true},
   {location:'rtr_resolution',id:stopped?'rtr_event_resolve_success':'rtr_event_resolve_escape'}
  ],async rt=>{
   assert.equal(rt.state.flags.rtr_broadcast_stopped,stopped);
   assert.equal(rt.state.flags.rtr_broadcast_succeeded,!stopped);
   assert.equal(rt.state.history.filter(x=>x.event==='rtr_final_reinforcement_modifier').length,stopped?0:1);
   assert.equal(rt.state.flags.rtr_prime_destroyed,stopped);
   assert.equal(rt.state.flags.rtr_prime_escaped,!stopped);
   assert.equal((await rt.completeObjective('rtr_obj_destroy_reaper')).blocked,false);
  });
 }
});
test('Popcorn Kibble plays optional Etan job or direct filming; failed checks and premature spotlight do not finish',async()=>{
 for(const etan of [true,false]){
  await playAuthoredPath('tales_red_popcorn_kibble',[
   {id:'pfk_event_spotlight',denied:true},
   {id:'pfk_event_rival_check',retry:true},{id:'pfk_event_hired'},
   ...(etan?[{id:'pfk_event_accept_etan_job'},{id:'pfk_event_spotlight',denied:true},{id:'pfk_event_deliver_plates'},{id:'pfk_event_resolve_climax'}]:[]),
   {id:'pfk_event_spotlight'}
  ],async rt=>{
   assert.equal(rt.state.flags.pfk_resolution_complete,true);
   assert.equal((await rt.completeObjective('pfk_obj_finish_movie_gig')).blocked,false);
   assert.equal(rt.state.flags.pfk_mission_complete,true);
  });
 }
});
test('native COMBAT_READY receipt cannot complete Red Knight defeat or reveal identity',async()=>{
 const rt=new AdventureRuntime(get('tales_red_one_red_night'),{rng,rulesAdapter:{resolve:async()=>({ok:true,resolved:true,passed:true,outcome:'COMBAT_READY'})}});
 await rt.start({mode:'OFFICIAL_ADVENTURE'});
 rt.state.flags.orn_grove_entered=true;
 const event={type:'RULES_RESULT',eventId:'orn_event_defeat_red_knight'};
 assert.deepEqual(await rt.processEvent({...event,ruleResult:{ok:true,resolved:true,passed:true,outcome:'COMBAT_READY'}},{source:'host'}),[]);
 const result=await rt.processEvent(event,{source:'host'});
 assert.equal(result[0]?.blockedByRules,true);
 assert.notEqual(rt.state.flags.orn_red_knight_defeated,true);
 assert.deepEqual(await rt.processEvent({type:'PLAYER_ACTION',eventId:'orn_event_reveal_identity'},{source:'host'}),[]);
});

test('Drummer and the Whale plays return with cargo, return without cargo and submarine takeover with reopens',async()=>{
 for(const ending of ['cargo','empty','takeover']){
  await playAuthoredPath('tales_red_drummer_whale',[
   {id:'dw_event_complete_standard',denied:true},
   {id:'dw_event_accept_job'},{id:'dw_event_find_container',hostResult:true},
   {id:'dw_event_begin_dive'},{id:'dw_event_rov_navigation',hostResult:true},
   {id:'dw_event_discover_militech'},
   ...(ending==='empty'?[]:[{id:'dw_event_recover_container'}]),
   {id:'dw_event_board_macdonnelson'},
   ...(ending==='takeover'?[{id:'dw_event_attempt_takeover'},{id:'dw_event_takeover_success',hostResult:true},{id:'dw_event_complete_takeover'}]:
    [{id:ending==='cargo'?'dw_event_return_with_container':'dw_event_return_without_container'},{id:'dw_event_complete_standard'}])
  ],async rt=>{
   assert.equal(rt.state.flags.dw_container_recovered,ending!=='empty');
   assert.equal(rt.state.flags.dw_submarine_taken,ending==='takeover');
   assert.equal(rt.state.flags.dw_fife_sub_reached,ending!=='takeover');
   assert.equal((await rt.completeObjective('dw_obj_trace_signal')).blocked,false);
   assert.equal(rt.state.flags.dw_mission_complete,true);
   assert.deepEqual(await rt.processEvent({type:'SCENE_RESOLUTION',eventId:'dw_event_complete_standard'},{source:'host'}),[]);
  });
 }
});

test('Hope Reborn rejects out-of-order handoff and premature final completion across six mission receipts and reloads',async()=>{
 const m=get('hope_reborn_campaign');
 let rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 const flags=['hr_mission_angels_share_complete','hr_mission_real_estate_rumble_complete','hr_mission_welcome_to_the_neighborhood_complete','hr_mission_devils_cut_complete','hr_mission_hopes_calling_complete','hr_mission_ripping_the_ripper_complete'];
 const missions=['angels_share','real_estate_rumble','welcome_to_the_neighborhood','devils_cut','hopes_calling','ripping_the_ripper'];
 for(let i=0;i<5;i++){
  assert.equal(rt.state.flags.hr_current_mission,missions[i]);
  assert.deepEqual(await rt.processEvent({type:'ON_FLAG',flag:flags[i]},{source:'host'}),[]);
  const future=flags[Math.min(i+1,4)];
  if(future!==flags[i]){
   rt.state.flags[future]=true;
   assert.deepEqual(await rt.processEvent({type:'ON_FLAG',flag:future},{source:'host'}),[]);
   delete rt.state.flags[future];
  }
  rt.state.flags[flags[i]]=true;
  assert.equal((await rt.processEvent({type:'ON_FLAG',flag:flags[i]},{source:'host'})).length,1);
  rt=new AdventureRuntime(m,{rng,state:rt.snapshot()});
  assert.equal(rt.state.flags.hr_current_mission,missions[i+1]);
  assert.deepEqual(await rt.processEvent({type:'ON_FLAG',flag:flags[i]},{source:'host'}),[]);
  assert.equal((await rt.completeObjective('hr_obj_campaign')).blocked,true);
 }
 rt.state.flags[flags[5]]=true;
 assert.equal((await rt.completeObjective('hr_obj_campaign')).blocked,false);
 assert.equal(rt.state.status,'COMPLETED');
 assert.equal(new AdventureRuntime(m,{rng,state:rt.snapshot()}).state.status,'COMPLETED');
});
test('Staying Vigilant plays both sides and voluntary switch to foe through authored events',async()=>{
 for(const route of ['friend','foe','switch']){
  await playAuthoredPath('tales_red_staying_vigilant',[
   {id:'sv_event_accept_job'},
   {id:route==='friend'?'sv_event_choose_tent_city':'sv_event_choose_alley'},
   {id:'sv_event_hardhat_resolved'},{id:'sv_event_learn_nat_truth'},
   {id:route==='foe'?'sv_event_choose_foe':'sv_event_choose_friend'},
   ...(route==='switch'?[{id:'sv_event_switch_to_foe'}]:[]),
   ...(route==='friend'?[{id:'sv_event_chase_escape'},{id:'sv_event_resolve_nomad_camp'}]:[{id:'sv_event_nat_killed'},{id:'sv_event_resolve_lowball'}])
  ],async rt=>{
   assert.equal(rt.state.flags.sv_side_friend,route==='friend');
   assert.equal(rt.state.flags.sv_side_foe,route!=='friend');
   assert.equal(rt.state.history.filter(x=>x.ending==='NOMAD_CAMP').length,route==='friend'?1:0);
   assert.equal(rt.state.history.filter(x=>x.ending==='LOWBALL').length,route==='friend'?0:1);
  });
 }
});
test('Bathed in Red plays four explicit exchange outcomes and rejects broad player trigger without event id',async()=>{
 const m=get('tales_red_bathed_in_red'),fresh=new AdventureRuntime(m,{rng});await fresh.start();
 assert.deepEqual(await fresh.processEvent({type:'PLAYER_ACCEPTS_CONTRACT'},{source:'host'}),[]);
 assert.equal(fresh.state.flags.bir_lilah_job_accepted,false);
 for(const [choice,ending] of [['dave','home'],['lilah','prickly'],['both','enemy'],['neither','jail']]){
  await playAuthoredPath('tales_red_bathed_in_red',[
   {id:'bir_event_ransomware'},{id:'bir_event_reach_home'},{id:'bir_event_learn_dave_truth'},
   {id:'bir_event_meet_lilah'},{id:'bir_event_accept_lilah_job'},{id:'bir_event_start_exchange'},
   {id:'bir_event_save_'+choice,...(['dave','lilah'].includes(choice)?{retry:true}:{})},
   {id:'bir_event_resolve_'+ending}
  ],async rt=>{
   for(const key of ['dave','lilah','both','neither'])assert.equal(rt.state.flags['bir_saved_'+key],choice===key);
   assert.equal(rt.state.flags.bir_part_two_war,choice==='both');
   assert.equal(rt.state.flags.bir_resolution_complete,true);
  });
 }
});

test('controller guides six Hope Reborn chapters using durable snapshots, ordered handoff and failed-save rollback',async()=>{
 const {CyberpunkAdventureController}=await import('../runtime/cyberpunk_adventure_controller_v2.js');
 const ids=['hope_reborn_angels_share','hope_reborn_real_estate_rumble','hope_reborn_welcome_neighborhood','hope_reborn_devils_cut','hope_reborn_hopes_calling','hope_reborn_ripping_ripper'];
 const flags=['hr_mission_angels_share_complete','hr_mission_real_estate_rumble_complete','hr_mission_welcome_to_the_neighborhood_complete','hr_mission_devils_cut_complete','hr_mission_hopes_calling_complete','hr_mission_ripping_the_ripper_complete'];
 const spine='hope_reborn_campaign',key='hopeRebornContinuityV1';
 let character={characterId:'guided-test',campaignState:{session:{campaignId:'hr-test'}},cash:1250},saved=null,reject=false;
 const setup=()=>{
  const controller=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async c=>{
   if(reject)return {ok:false};saved=JSON.parse(JSON.stringify(c));return {ok:true};
  }});
  for(const id of [spine,...ids])controller.registry.register(get(id));
  controller.positionAtModuleLocation=async()=>({ok:true,resolved:true});
  return controller;
 };
 let controller=setup();
 await controller.start(spine);
 assert.equal(saved.campaignState[key].currentIndex,-1);
 await assert.rejects(controller.start(ids[2]),/HOPE_REBORN_EXPECTED_FIRST_MISSION/);
 await controller.start(ids[0]);
 for(let i=0;i<ids.length;i++){
  const next=i===ids.length-1?spine:ids[i+1];
  assert.equal(character.campaignState.adventureState.adventureId,ids[i]);
  await assert.rejects(controller.start(next),/HOPE_REBORN_MISSION_NOT_COMPLETE/);
  // Inject a completed mission fixture, not a real mission playthrough.
  const state=character.campaignState.adventureState;
  state.status='COMPLETED';state.flags[flags[i]]=true;
  state.history.push({summary:'chapter receipt '+i});state.relationshipStates['contact-'+i]={value:i};
  if(i===2){
   const before=JSON.parse(JSON.stringify(character.campaignState[key]));
   reject=true;await assert.rejects(controller.start(next),/START_SAVE_CHARACTER_FAILED/);
   assert.deepEqual(character.campaignState[key],before);
   assert.equal(character.campaignState.adventureState.adventureId,ids[i]);
   reject=false;
  }
  await controller.start(next);
  assert.equal(saved.campaignState[key].completed.length,i+1);
  assert.equal(saved.campaignState[key].completed[i].state.history.at(-1).summary,'chapter receipt '+i);
  assert.equal(saved.campaignState[key].completed[i].state.relationshipStates['contact-'+i].value,i);
  assert.equal(saved.campaignState.adventureState.flags[flags[i]],true);
  assert.equal(saved.cash,1250);
  character=JSON.parse(JSON.stringify(saved));controller=setup();
 }
 assert.equal(character.campaignState[key].status,'COMPLETED');
 assert.equal(character.campaignState.adventureState.status,'COMPLETED');
 assert.equal(character.campaignState[key].completed.length,6);
 // A standalone chapter is still available when no guided ledger exists.
 character={characterId:'standalone-test',campaignState:{}};controller=setup();
 await controller.start(ids[4]);assert.equal(character.campaignState.adventureState.adventureId,ids[4]);
 assert.equal(character.campaignState[key],undefined);
});

test('authored climax auto-closes Ripping the Ripper and supplies required handoff without manual objective call',async()=>{
 const m=get('hope_reborn_ripping_ripper');
 for(const [flag,id] of [['rr_ripper_dead','rr_event_early_death'],['rr_ripper_resolved','rr_event_hope_home']]){
  const rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
  assert.deepEqual(await rt.processEvent({type:'ON_FLAG',flag,eventId:id},{source:'host'}),[]);
  rt.state.flags[flag]=true;
  assert.equal((await rt.processEvent({type:'ON_FLAG',flag,eventId:id},{source:'host'})).length,1);
  assert.equal(rt.state.flags.hr_mission_ripping_ripper_complete,true);
  assert.equal(rt.state.completedObjectiveIds.includes('rr_obj_ripper'),true);
  assert.equal(rt.state.status,'COMPLETED');
  const restored=new AdventureRuntime(m,{rng,state:rt.snapshot()});
  const n=restored.state.campaignConsequences.length;
  assert.deepEqual(await restored.processEvent({type:'ON_FLAG',flag,eventId:id},{source:'host'}),[]);
  assert.equal(restored.state.campaignConsequences.length,n);
 }
});
test('Angel climax changes scene and completes only after authored crisis and resolved outcome',async()=>{
 const m=get('hope_reborn_angels_share'),rt=new AdventureRuntime(m,{rng});await rt.start({mode:'OFFICIAL_ADVENTURE'});
 await rt.enterLocation('as_from_the_ashes');
 assert.notEqual(rt.state.status,'COMPLETED');
 await rt.enterLocation('as_hope_disaster');
 rt.state.flags.as_climax_resolved=true;
 await rt.processEvent({type:'ON_FLAG',flag:'as_climax_resolved'},{source:'host'});
 assert.equal(rt.state.currentLocationId,'as_from_the_ashes');
 assert.equal(rt.state.currentSceneId,'as_scene_resolution');
 assert.equal(rt.state.flags.hr_mission_angels_share_complete,true);
 assert.equal(rt.state.status,'COMPLETED');
 const reopened=new AdventureRuntime(m,{rng,state:rt.snapshot()});
 assert.equal(reopened.state.completedObjectiveIds.includes('as_obj_survive_night'),true);
});

test('controller completion cannot override authored conditions, fabricate another module or duplicate legacy after reload',async()=>{
 const {CyberpunkAdventureController}=await import('../runtime/cyberpunk_adventure_controller_v2.js');
 const m=get('tales_red_agents_of_desire'),seed=new AdventureRuntime(m,{rng});await seed.start();
 let character={characterId:'complete-audit',campaignState:{adventureState:seed.snapshot()}},saved=null,reject=false,saves=0;
 const setup=()=>{
  const ctl=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async c=>{
   saves++;if(reject)return {ok:false};saved=JSON.parse(JSON.stringify(c));return {ok:true};
  }});ctl.registry.register(m);return ctl;
 };
 let ctl=setup();
 await assert.rejects(ctl.completeActiveAdventure({summary:'premature'}),/ADVENTURE_COMPLETION_CONDITIONS_NOT_MET/);
 assert.equal(saves,0);assert.equal(character.campaignState.adventureState.status,'ACTIVE');
 character.campaignState.adventureState.flags.aod_resolution_complete=true;
 await assert.rejects(ctl.completeActiveAdventure({moduleId:'wrong-module'}),/ADVENTURE_OUTCOME_ID_MISMATCH/);
 reject=true;
 await assert.rejects(ctl.completeActiveAdventure({summary:'completed'}),/COMPLETE_ADVENTURE_SAVE_FAILED/);
 assert.equal(character.campaignState.adventureState.status,'ACTIVE');
 assert.equal(character.continuityLegacy,undefined);
 assert.equal(character.campaignState.continuityLegacy,undefined);
 assert.equal(ctl.continuity.legacyByCharacterId.has(character.characterId),false);
 reject=false;
 await Promise.all([ctl.completeActiveAdventure({summary:'completed'}),ctl.completeActiveAdventure({summary:'duplicate'})]);
 assert.equal(saved.campaignState.adventureState.status,'COMPLETED');
 assert.equal(saved.continuityLegacy.deeds.length,1);
 assert.deepEqual(saved.continuityLegacy.completedAdventures,[m.id]);
 character=JSON.parse(JSON.stringify(saved));ctl=setup();
 await ctl.completeActiveAdventure({summary:'duplicate after reopen'});
 assert.equal(character.continuityLegacy.deeds.length,1);
 assert.equal(saves,2);
});
test('controller manual completion refuses failed adventure even if success flag is present',async()=>{
 const {CyberpunkAdventureController}=await import('../runtime/cyberpunk_adventure_controller_v2.js');
 const m=get('tales_red_agents_of_desire'),rt=new AdventureRuntime(m,{rng});await rt.start();
 rt.state.status='FAILED';rt.state.flags.aod_resolution_complete=true;
 const character={characterId:'failed-audit',campaignState:{adventureState:rt.snapshot()}};
 const ctl=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async()=>{throw Error('must not save')}});
 ctl.registry.register(m);
 await assert.rejects(ctl.completeActiveAdventure(),/ADVENTURE_ALREADY_FAILED/);
 assert.equal(character.campaignState.adventureState.status,'FAILED');
});

test('Reaping Reaper consumes only matching committed combat round receipts in the transmitter, once per saved round',async()=>{
 const {CyberpunkAdventureController}=await import('../runtime/cyberpunk_adventure_controller_v2.js');
 const m=get('tales_red_reaping_reaper'),seed=new AdventureRuntime(m,{rng});await seed.start();
 await seed.enterLocation('rtr_virtex_transmitter');
 let character={characterId:'round-audit',campaignState:{adventureState:seed.snapshot()},combatState:{}},saved=null,reject=false;
 const setup=()=>{
  const ctl=new CyberpunkAdventureController({getCharacter:()=>character,saveCharacter:async c=>{
   if(reject)return {ok:false};saved=JSON.parse(JSON.stringify(c));return {ok:true};
  }});ctl.registry.register(m);return ctl;
 };
 let ctl=setup();
 const pulse=(i,action='advance_turn',match=true)=>{
  const id='mechanic-round-'+i;
  character.combatState.lastResolution={requestId:id,mechanic:'combat',action};
  character.campaignState.lastWorldTimeProjection={originRequestId:match?id:'different',before:{elapsedSeconds:3*(i-1)},after:{elapsedSeconds:3*i},secondsAdvanced:3};
  return ctl.notify('ON_COMBAT_ROUND',{requestId:id});
 };
 const clock=()=>character.campaignState.adventureState.activeClockStates.rtr_clock_broadcast.current;
 await pulse(1,'initiative');assert.equal(clock(),0);
 await pulse(1,'advance_turn',false);assert.equal(clock(),0);
 await pulse(1);assert.equal(clock(),1);
 await pulse(1);assert.equal(clock(),1);
 reject=true;await assert.rejects(pulse(2),/ADVENTURE_ROUND_SAVE_FAILED/);assert.equal(clock(),1);
 reject=false;await pulse(2);assert.equal(clock(),2);
 character=JSON.parse(JSON.stringify(saved));ctl=setup();
 await pulse(2);assert.equal(clock(),2);
 for(let i=3;i<=5;i++)await pulse(i);
 assert.equal(clock(),5);
 assert.equal(character.campaignState.adventureState.flags.rtr_broadcast_succeeded,true);
 assert.equal(character.campaignState.adventureState.flags.rtr_first_operation_complete,true);
 await pulse(6);assert.equal(clock(),5);
 assert.equal(character.campaignState.adventureState.history.filter(x=>x.event==='rtr_final_reinforcement_modifier').length,1);
});
