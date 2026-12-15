import com.braseiro.cyberpunkred.dice.DiceFramePolicy;
import com.braseiro.cyberpunkred.dice.DiceRollSpec;
import com.braseiro.cyberpunkred.dice.PhysicalDiceEngine;
public final class DiceFramePolicyTest {
 static int checks;
 static void require(boolean expression,String label){checks++;if(!expression)throw new AssertionError(label);}
 public static void main(String[] args){
  DiceFramePolicy p=new DiceFramePolicy();
  require(p.quality()==2,"initial high quality");
  require(p.observeFrame(120)==2,"one stalled frame");
  require(p.observeFrame(140)==0,"severe stall drops quality promptly");
  for(int i=0;i<44;i++)p.observeFrame(16);
  require(p.quality()==0,"recover gradually");
  require(p.observeFrame(16)==1,"recover to medium");
  for(int i=0;i<45;i++)p.observeFrame(16);
  require(p.quality()==2,"recover to high");
  p.observeFrame(40);p.observeFrame(40);
  require(p.observeFrame(40)==1,"sustained slow frames reduce quality");
  require(p.observeFrame(Double.NaN)==1,"invalid timing ignored");
  require(DiceFramePolicy.accumulate(.05,.1)>.149,"carry backlog");
  require(DiceFramePolicy.accumulate(.2,4)==.5,"bounded backlog on severe stalls");
  require(DiceFramePolicy.accumulate(-1,Double.NaN)==0,"invalid elapsed safe");
  DiceRollSpec spec=DiceRollSpec.parse("2d10+3","Normal");
  for(long seed=1;seed<=16;seed++){
   PhysicalDiceEngine.Session direct=PhysicalDiceEngine.create(spec,seed);
   while(!direct.isComplete())direct.step();
   PhysicalDiceEngine.Session delayed=PhysicalDiceEngine.create(spec,seed);
   double debt=0,wall=0;int frame=0;
   double[] timings={.016,.016,.45,.8,.016,.12,.4,.016};
   while(!delayed.isComplete()&&frame<300){
    double elapsed=timings[frame++%timings.length];wall+=elapsed;
    debt=DiceFramePolicy.accumulate(debt,elapsed);
    int sub=0;
    while(debt>=PhysicalDiceEngine.FIXED_DT&&sub<DiceFramePolicy.MAX_STEPS_PER_FRAME&&!delayed.isComplete()){
     delayed.step();debt-=PhysicalDiceEngine.FIXED_DT;sub++;
    }
   }
   require(delayed.isComplete(),"delayed frames finish seed "+seed);
   require(direct.result().physicalFaces.equals(delayed.result().physicalFaces),"same physical top faces seed "+seed);
   require(direct.result().dice.equals(delayed.result().dice),"same logical dice seed "+seed);
   require(direct.steps()==delayed.steps(),"same fixed physics steps seed "+seed);
   require(wall<27,"bounded simulated delay seed "+seed);
  }
  System.out.println("DICE_FRAME_POLICY_PASS: "+checks+" assertions; 16 identical physical replays under irregular frames");
 }
}
