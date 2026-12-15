package habitat;

import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import java.beans.PropertyChangeListener;
import javax.swing.*;

public final class AtlasEditorProvider implements FileEditorProvider, DumbAware {
    static final class Sheet extends LightVirtualFile {
        final Atlas atlas;
        Sheet(Atlas a){super("Habitat · 工程地图");atlas=a;setWritable(false);}
    }
    public boolean accept(Project p,VirtualFile file){return file instanceof Sheet;}
    public String getEditorTypeId(){return "habitat.atlas";}
    public FileEditorPolicy getPolicy(){return FileEditorPolicy.HIDE_DEFAULT_EDITOR;}
    public FileEditor createEditor(Project p,VirtualFile f){return new Page((Sheet)f);}
    static final class Page extends UserDataHolderBase implements FileEditor {
        final Sheet file;
        final Atlas.View view;
        Page(Sheet file){this.file=file;view=file.atlas.new View(false);}
        public JComponent getComponent(){return view.host;}
        public JComponent getPreferredFocusedComponent(){return view;}
        public VirtualFile getFile(){return file;}
        public String getName(){return "工程地图";}
        public void setState(FileEditorState state){}
        public boolean isModified(){return false;}
        public boolean isValid(){return !file.atlas.dead;}
        public void addPropertyChangeListener(PropertyChangeListener l){}
        public void removePropertyChangeListener(PropertyChangeListener l){}
        public void dispose(){file.atlas.views.remove(view);}
    }
}
