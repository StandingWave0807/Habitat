package habitat;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.ui.popup.*;
import com.intellij.openapi.vfs.VirtualFile;
import java.awt.*;
import javax.swing.*;
import static habitat.Ink.*;

/** One native editor and its exact document version. No tool window or background editor. */
final class EditorContext {
    record Selection(Editor editor,VirtualFile file,String text,int start,int end,long stamp){
        boolean valid(){
            return !editor.isDisposed()&&file.isValid()&&editor.getDocument().getModificationStamp()==stamp&&
                    FileDocumentManager.getInstance().getFile(editor.getDocument())==file;
        }
        boolean current(NoteLayer layer,String path){
            return valid()&&available(layer,editor)&&path.equals(relative(layer,file));
        }
        AtlasData.Anchor anchor(String path){
            var d=editor.getDocument();
            int first=d.getLineNumber(start),last=d.getLineNumber(Math.max(start,end-1));
            int lo=d.getLineStartOffset(first),hi=d.getLineEndOffset(last);
            if(hi-lo>ProjectFiles.MAX_CHARS)return null;
            var full=d.getImmutableCharSequence().subSequence(lo,hi);
            return new AtlasData.Anchor(path,first+1,last+1,AtlasData.digest(full.toString()));
        }
    }
    record Range(int start,int end){
        static Range read(Editor e){
            var selection=e.getSelectionModel();
            return new Range(selection.getSelectionStart(),selection.getSelectionEnd());
        }
        boolean matches(Editor e){return !e.isDisposed()&&equals(read(e));}
    }
    static boolean available(NoteLayer layer,Editor ed){
        return !layer.dead&&!layer.project.isDisposed()&&layer.root!=null&&ed!=null&&!ed.isDisposed()&&!ed.isViewer()&&
                ed.getCaretModel().getCaretCount()==1&&TrustedProjects.isProjectTrusted(layer.project)&&
                FileEditorManager.getInstance(layer.project).getSelectedTextEditor()==ed;
    }
    static String relative(NoteLayer layer,VirtualFile file){
        if(file==null||!file.isValid()||!file.isInLocalFileSystem()||layer.root==null)return null;
        var path=file.toNioPath().toAbsolutePath().normalize();
        if(!path.startsWith(layer.root))return null;
        var name=layer.root.relativize(path).toString().replace('\\','/');
        return ProjectFiles.accepted(name)?name:null;
    }
    static Selection capture(NoteLayer layer,Editor ed,int start,int end){
        if(!available(layer,ed))return null;
        var d=ed.getDocument();
        var file=FileDocumentManager.getInstance().getFile(d);
        if(relative(layer,file)==null||d.getTextLength()>ProjectFiles.MAX_CHARS||
                start<0||end>d.getTextLength()||end<=start||end-start>12000)return null;
        String text=d.getImmutableCharSequence().subSequence(start,end).toString();
        return text.isBlank()?null:new Selection(ed,file,text,start,end,d.getModificationStamp());
    }
    static String executable(){
        String configured=System.getenv("HABITAT_CODEX");
        if(configured!=null&&!configured.isBlank())return configured;
        try(var stream=EditorContext.class.getResourceAsStream("/habitat/local-cli.txt")){
            if(stream!=null){
                String path=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).strip();
                if(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(path)))return path;
            }
        }catch(Exception ignored){}
        // Check the path again on retry. A new installation may be newer than this IDE's PATH.
        for(String dir:new String[]{System.getProperty("user.home")+"/.local/bin",
                System.getenv("LOCALAPPDATA")+"/Microsoft/WindowsApps"}){
            var path=java.nio.file.Path.of(dir,"codex.exe");
            if(path.isAbsolute()&&java.nio.file.Files.isRegularFile(path))return path.toString();
        }
        return "codex.exe";
    }
    static void navigate(Editor ed,int at,com.intellij.openapi.project.Project project){
        com.intellij.openapi.command.CommandProcessor.getInstance().executeCommand(project,()->{
            com.intellij.openapi.fileEditor.ex.IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation();
            ed.getSelectionModel().removeSelection();
            ed.getCaretModel().moveToOffset(at);
            ed.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
        },Lang.t("阅读说明"),null);
    }
    static void unfoldAt(Editor editor,int offset){
        var folding=editor.getFoldingModel();
        if(!folding.isOffsetCollapsed(offset))return;
        folding.runBatchFoldingOperation(()->{
            for(var region:folding.getAllFoldRegions())
                if(region.isValid()&&!region.isExpanded()&&region.getStartOffset()<=offset&&offset<region.getEndOffset())
                    region.setExpanded(true);
        });
    }

    static int width(Editor ed,int preferred){
        int space=ed.getScrollingModel().getVisibleArea().width-s(32);
        return space>0?Math.min(s(preferred),Math.max(s(262),space)):s(preferred);
    }
    static JTextArea message(){
        var area=new JTextArea();
        area.setOpaque(false);area.setEditable(false);area.setWrapStyleWord(true);area.setLineWrap(true);
        area.setFont(font(13,false));area.setForeground(sub);area.setBorder(null);
        return area;
    }
    static JBPopup show(Editor ed,int offset,JPanel shell,JComponent focus,Runnable onClose){
        var popup=JBPopupFactory.getInstance().createComponentPopupBuilder(shell,focus)
            .setRequestFocus(true).setMovable(true).setResizable(true)
            .setCancelOnClickOutside(true).setBorderColor(line).createPopup();
        popup.addListener(new JBPopupListener(){
            @Override public void onClosed(LightweightWindowEvent event){onClose.run();}
        });
        if(ed.isDisposed()||!ed.getContentComponent().isShowing()){popup.cancel();return popup;}
        var pos=ed.offsetToXY(Math.min(ed.getDocument().getTextLength(),Math.max(0,offset)));
        var view=ed.getScrollingModel().getVisibleArea();
        int h=shell.getPreferredSize().height, gap=ed.getLineHeight()+s(4);
        pos.y=pos.y+gap+h>view.y+view.height&&pos.y-h-s(4)>=view.y?pos.y-h-s(4):pos.y+gap;
        pos.y=Math.max(view.y,Math.min(pos.y,view.y+view.height-h));
        pos.x=Math.max(view.x,Math.min(pos.x,view.x+view.width-shell.getPreferredSize().width));
        popup.show(new com.intellij.ui.awt.RelativePoint(ed.getContentComponent(),pos));
        return popup;
    }
}
