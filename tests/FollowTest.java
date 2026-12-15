package habitat;
public class FollowTest {
 public static void main(String[] args){
  for(int mask=0;mask<8;mask++){
   boolean actual=MapWindow.Panel.shouldFollow((mask&1)!=0,(mask&2)!=0,(mask&4)!=0);
   if(actual!=(mask==1))throw new AssertionError();
  }
  for(int groups=1;groups<=48;groups++){
   int last=-1;
   for(int x=0;x<350;x++){
    int current=Presence.replayGroup(x,350,groups);
    if(current<last||current>last+1||current>=groups)throw new AssertionError("skipped playback group");
    last=current;
   }
   if(last!=groups-1||Presence.replayGroup(-1,350,groups)!=0||
      Presence.replayGroup(350,350,groups)!=groups-1)throw new AssertionError("playback bounds");
  }
  var added=new Presence.Change(1,1,1,2);
  var removed=new Presence.Change(1,2,1,1);
  String base="a\nb\n",extra="a\n新行\nb\n";
  diff(base,extra,added);
  diff(extra,base,removed);
  diff(base,base);
  diff("","x",new Presence.Change(0,0,0,1));
  diff("x","",new Presence.Change(0,1,0,0));
  diff("x\nm\ny","z\nm\nw",new Presence.Change(0,1,0,1),new Presence.Change(2,3,2,3));
  diff("a","a\n",new Presence.Change(0,1,0,1));
  diff("a\n".repeat(800),"b\n".repeat(800),new Presence.Change(0,800,0,800));
  System.out.println("Follow gate, replay positions and changes OK");
 }
 static void diff(String oldText,String newText,Presence.Change... expected){
  var actual=new Presence.Clip("test",oldText,newText).changes();
  if(!actual.equals(java.util.List.of(expected)))throw new AssertionError(actual);
 }
}
