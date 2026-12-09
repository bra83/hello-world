import test from 'node:test';
import assert from 'node:assert/strict';
import {createCharacter,validateCharacter,serializeCharacter,deserializeCharacter,skillImprovementQuote,improveSkill} from '../adapter/character_rules.mjs';
test('IP exact cost, cap and immutability',()=>{
 for(let rank=0;rank<10;rank++)for(const [id,mul] of [['perception',20],['autofire',40],['paramedic',40]]){
  const c={skills:{[id]:rank},improvementPoints:1000};
  const q=skillImprovementQuote(c,id);
  assert.equal(q.cost,(rank+1)*mul);
  const x=improveSkill(c,id);assert.equal(x.character.skills[id],rank+1);
  assert.equal(x.character.improvementPoints,1000-q.cost);
  assert.deepEqual(c,{skills:{[id]:rank},improvementPoints:1000});
 }
 assert.equal(improveSkill({skills:{perception:10},improvementPoints:1000},'perception').reason,'rank-cap');
 assert.equal(improveSkill({skills:{perception:4},improvementPoints:99},'perception').reason,'insufficient-ip');
 assert.equal(improveSkill({skills:{},improvementPoints:100},'fake').reason,'unknown-skill');
});
test('campaign export survives skill advancement beyond creation limits',()=>{
 const c=createCharacter({method:'complete',role:'solo',rng:()=>0.43,name:'Regression'});
 c.improvementPoints=1000;c.skills.perception=6;
 const next=improveSkill(c,'perception').character;
 assert.equal(next.skills.perception,7);
 assert.equal(validateCharacter(next).ok,false);
 const result=validateCharacter(next,{campaign:true});assert.equal(result.ok,true,result.errors.join('; '));
 const restored=deserializeCharacter(serializeCharacter(next));assert.equal(restored.skills.perception,7);assert.equal(restored.improvementPoints,next.improvementPoints);
});
