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
