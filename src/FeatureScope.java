package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static habitat.AtlasData.*;
import static habitat.FeatureTask.*;

/** Resolve metadata off the event thread. Bind only immutable, approved editor ranges. */
final class FeatureScope {
    record Source(VirtualFile file,Document document,long stamp,CharSequence snapshot) {}
    record Target(VirtualFile file,Document doc,RangeMarker marker,Block block,Anchor original) {
        boolean valid(){
            if(!marker.isValid()||!file.isValid()||!doc.isWritable()||!file.isWritable()||
                FileDocumentManager.getInstance().getCachedDocument(file)!=doc)return false;
            int lo=marker.getStartOffset(),hi=marker.getEndOffset();
            return lo>=0 && hi>lo && hi<=doc.getTextLength()&&
                block.text().contentEquals(doc.getImmutableCharSequence().subSequence(lo,hi));
        }
    }
    record Prepared(Node node,Request request,List<Target> targets) {
        void release(){for(var t:targets)t.marker.dispose();}
    }
    final FeatureFlow flow;
    final MapWindow.Panel ui;
    final Atlas atlas;
    int generation;
    boolean checking;
    FeatureScope(FeatureFlow flow){
        this.flow=flow;ui=flow.ui;atlas=flow.desk.atlas;
    }
    void reset(){generation++;checking=false;}
    private void later(int ticket,Runnable action){
        ApplicationManager.getApplication().invokeLater(()->{
            if(ticket!=generation||ui.disposed||ui.project.isDisposed())return;
            try{action.run();}catch(RuntimeException e){error("范围已失效，请重新选择");}
        });
    }
    private void error(String why){
        checking=false;ui.state.setText(why);flow.deck.hint.setText(why);flow.desk.sync();
    }
    static ProjectFiles.Item verify(Path root,String name)throws IOException{
        if(!ProjectFiles.accepted(name))throw new IOException("不支持的路径");
        Path p=root.resolve(name);
        var a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(a.size()>1_000_000)throw new IOException("文件过大");
        var item=new ProjectFiles.Item(name,a.size(),a.lastModifiedTime(),a.fileKey(),"",0);
        ProjectFiles.verify(root,item);
        return item;
    }
    void send(boolean writing){
        if(checking||ui.busy||ui.disposed||!flow.reviewing()||writing&&ui.unresolved())return;
        if(atlas.root==null||!TrustedProjects.isProjectTrusted(ui.project)){error("需要可信本地工程");return;}
        var node=flow.deck.node;
        String question=ui.question.getText().strip();
        if(question.isBlank()){error("请先写下要求");return;}
        List<Anchor> chosen=List.copyOf(flow.deck.checked);
        if(writing&&chosen.isEmpty()){error("请先选择要改写的代码段");return;}
        if(chosen.size()>MAX){error("请缩小范围");return;}
        if(flow.desk.deferForResume(()->send(writing)))return;
        String title=node.title,notes=node.description;
        int ticket=++generation;checking=true;
        ui.state.setText("本机核对中 · 尚未发送");flow.desk.sync();
        atlas.io.execute(()->{
            try{
                var files=new LinkedHashMap<String,VirtualFile>();
                var metadata=new HashMap<String,ProjectFiles.Item>();
                for(var a:chosen){
                    if(files.containsKey(a.path()))continue;
                    var item=verify(atlas.root,a.path());
                    Path path=atlas.root.resolve(a.path());
                    var file=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
                    if(file==null||!file.isValid()||file.isDirectory()||!file.toNioPath().normalize().equals(path))
                        throw new IOException("文件不可用");
                    files.put(a.path(),file);metadata.put(a.path(),item);
                }
                later(ticket,()->{
                    var snapshots=new HashMap<String,Source>();
                    for(var entry:files.entrySet()){
                        var f=entry.getValue();
                        if(!f.isValid()||f.getFileType().isBinary()){error("文件不可用");return;}
                        Document d=FileDocumentManager.getInstance().getDocument(f);
                        if(d==null||d.getTextLength()>ProjectFiles.MAX_CHARS||writing&&(!d.isWritable()||!f.isWritable())){
                            error("所选范围不可用或文件过大");return;
                        }
                        snapshots.put(entry.getKey(),new Source(f,d,d.getModificationStamp(),d.getImmutableCharSequence()));
                    }
                    atlas.io.execute(()->{
                        try{
                            var blocks=new ArrayList<Block>();
                            for(Anchor a:chosen)blocks.add(resolve(a,snapshots.get(a.path()).snapshot.toString()));
                            var request=new Request(title,notes,blocks);
                            for(var item:metadata.values())ProjectFiles.verify(atlas.root,item);
                            later(ticket,()->{
                                checking=false;
                                if(!flow.reviewing()||ui.busy||!TrustedProjects.isProjectTrusted(ui.project)||
                                   !ui.question.getText().strip().equals(question)||writing!=flow.desk.compose||
                                   !chosen.equals(List.copyOf(flow.deck.checked))||!node.title.equals(title)||!notes.equals(node.description)||
                                   atlas.data.find(node.id)!=node||!node.anchors.containsAll(flow.available.keySet())){
                                    error("范围或问题已变化，请重新发送");return;
                                }
                                var updates=new LinkedHashMap<Anchor,Anchor>();
                                for(int i=0;i<blocks.size();i++){
                                    var block=blocks.get(i);
                                    Source source=snapshots.get(block.anchor().path());
                                    if(!source.file.isValid()||source.document.getModificationStamp()!=source.stamp||
                                        !block.anchor().path().equals(atlas.relativePath(source.file))||
                                        FileDocumentManager.getInstance().getCachedDocument(source.file)!=source.document){
                                        error("源码已变化，请重新核对");return;
                                    }
                                    if(!block.anchor().equals(chosen.get(i)))updates.put(chosen.get(i),block.anchor());
                                }
                                if(!updates.isEmpty()){
                                    flow.available.replaceAll((original,old)->updates.getOrDefault(old,old));
                                    flow.deck.choose(node,flow.available,blocks.stream().map(Block::anchor).toList());
                                    error("位置移动，已更新行号 · 核对后再发送");return;
                                }
                                var targets=new ArrayList<Target>();
                                try{
                                    if(writing)for(var block:blocks){
                                        var a=block.anchor();var source=snapshots.get(a.path());var d=source.document;
                                        int start=d.getLineStartOffset(a.first()-1),end=d.getLineEndOffset(a.last()-1);
                                        if(d.getRangeGuard(start,end)!=null)throw bad("所选位置只读");
                                        Anchor original=flow.available.entrySet().stream().filter(e->e.getValue().equals(a))
                                            .map(Map.Entry::getKey).findFirst().orElseThrow();
                                        targets.add(new Target(source.file,d,d.createRangeMarker(start,end),block,original));
                                    }
                                    ui.dispatchFeature(question,writing,new Prepared(node,request,targets));
                                }catch(RuntimeException ex){for(var t:targets)t.marker.dispose();throw ex;}
                            });
                        }catch(IllegalArgumentException e){later(ticket,()->error(e.getMessage()));}
                        catch(Exception e){later(ticket,()->error("文件已变化，请重新选择"));}
                    });
                });
            }catch(Exception e){later(ticket,()->error("关联路径不可用，请检查所选范围"));}
        });
    }
}
