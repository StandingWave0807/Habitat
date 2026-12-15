package habitat;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;

/** An IDE file switch can pump nested EDT events. Schedule the next model event only
 * after the previous callback has returned, including completion and decisions. */
final class EditorEvents implements Executor {
    private final Executor later;
    private final ArrayDeque<Runnable> queue=new ArrayDeque<>();
    private boolean scheduled;
    EditorEvents(Executor later){this.later=later;}
    @Override public void execute(Runnable callback){
        synchronized(queue){
            queue.addLast(callback);
            if(scheduled)return;
            scheduled=true;
        }
        later.execute(this::runOne);
    }
    private void runOne(){
        Runnable callback;
        synchronized(queue){callback=queue.removeFirst();}
        try{callback.run();}
        finally{
            boolean more;
            synchronized(queue){more=scheduled=!queue.isEmpty();}
            if(more)later.execute(this::runOne);
        }
    }
}
