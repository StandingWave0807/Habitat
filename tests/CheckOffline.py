"""Verify isolated fixture outputs. Run from the repository root, after IDE shutdown."""
import sys,subprocess
from pathlib import Path
import zipfile,re
directory=Path(sys.argv[1])
java=Path(sys.argv[2])
def verify(app,folder):
    assert app in {'PyCharm','IDEA','Luma','Reading'} and re.fullmatch(r'offline-[0-9a-f]{10}',folder)
    run=directory/folder
    lines=(run/'result.txt').read_text('utf8')
    assert lines.strip().endswith('PASS') and 'FAIL' not in lines
    log=(run/'log/idea.log').read_text(encoding="utf8",errors="replace")
    assert 'IDE SHUTDOWN' in log and not re.search(r'\]\s+(?:SEVERE|ERROR) -',log)
    args=(run/'args').read_text('utf8')
    assert '-DhabitatOffline=true' in args and '-DhabitatLiveCodex=true' not in args
    with zipfile.ZipFile('build/Habitat.jar') as jar,zipfile.ZipFile(run/'plugins/Habitat/lib/Habitat.jar') as tested:
        for name in jar.namelist():
            if name.endswith('.class'):assert jar.read(name)==tested.read(name),name
    dest=Path('docs/evidence/2.8.0')
    dest.mkdir(exist_ok=True,parents=True)
    if app=='Reading':
        assert 'Opened one child directly from the module' in lines
        assert 'before the tool window opened' in lines and 'No selection, thread or turn.' in lines
        for file in (run/'sample/src').glob('*.java'):
            assert file.read_bytes()==(Path('src')/file.name).read_bytes(),file.name
        for name in ['project.hab','atlas.json']:
            assert (run/'sample/.habitat'/name).read_bytes()==(Path('build/map/.habitat')/name).read_bytes()
        (dest/'Reading.txt').write_text(lines+'Source, atlas and notes unchanged. Product classes identical.\n',encoding='utf8')
        print('Habitat cold open and three reading links PASS.')
        return
    if app=='Luma':
        assert 'All five anchors stayed matched after layout.' in lines
        assert 'Panorama to persisted flow' in lines and 'Native test jump and return' in lines
        assert all((run/(s+'.png')).is_file() for s in ['flow-206','flow-360','evidence-360','panorama-360'])
        assert 'Every stored guide fits one row on first open.' in lines
        assert 'Read both styles in the editor' in lines
        assert 'All guide widths matched' in lines and 'two returns preserved' in lines and 'Confirmed Graph edge' in lines
        assert 'No thread or turn.' in lines
        for part in ["test_loader.py","app.py","images/__init__.py","images/network.py",'.habitat/atlas.json','.habitat/project.hab','images/loader.py','storage.py']:
            assert (run/'sample'/part).read_bytes()==(Path("example-luma")/part).read_bytes(),part
        subprocess.run([sys.executable,'-B','test_loader.py'],cwd=run/'sample',check=True)
        (dest/'Luma.txt').write_text(lines+"Class files identical to final JAR. Atlas and notes unchanged. All six offline cache tests passed.\n",encoding="utf8")
        print("Luma cold start and six cache behavior tests PASS.")
        return
    for step in ["Conflict candidate shown separately and excluded from conversation history.", "Learn and Pro share the same input label and keyboard guidance.", "Local intent routing kept a vague edit local.", "Read and prepare reached the verified line.",
                 "Design used text only.", "Confirmed local rewrite streamed on the selection.",
                 "Inline rewrite kept the sidebar draft private", "Stopping at the blue marker left the source unchanged.",
                 "bookmark restored original editor selection", "Concurrent manual edit and model candidate both retained."]:
        assert step in lines,step
    for shot in ["reading", "preparing", "waiting", "overlap", "ask-here", "pair-write-206", "pair-start-206", "confirm-206"]:
        assert (run/(shot+".png")).is_file(),shot
    assert 'Collapsed and reopened writing details without touching the live target.' in lines
    assert 'Compact header, expansion, local syntax, example and return to original source passed. No extra turn.' in lines
    assert all((run/x).is_file() for x in ('syntax.png','evidence.png','compact.png','detail.png','live-expanded.png'))
    assert 'on a second partial write. User caret unchanged.' in lines
    stop_target='caret' if app=='IDEA' else 'signature'
    assert f'Clicked the live {stop_target} in the next file.' in lines
    assert 'Atomic edit marked only the final offset and cleared it without a replay.' in lines
    assert all((run/file).is_file() for file in ['in-progress.png','cursor-next.png','editor-notes.png'])
    assert 'Cursor stayed in the visible editor on the next append.' in lines
    assert 'Saved design decision and separate local plan recovered' in lines
    assert 'Local task and answer search' in lines
    for name in ['tasks','question','questions']:
        assert all((run/(name+'-'+str(width)+'.png')).is_file() for width in [206,252,360,460])
    assert 'First run: skip, reopen, browser, cancel, retry, confirmation. No thread or turn. Draft intact.' in lines
    for state in ('intro','auth','ready'):
        assert all((run/f'{state}-{width}.png').is_file() for width in (206,252,360,460))
    assert 'Catalog and effort selection before binding' in lines
    assert 'Empty source returned' in lines and 'Empty and unsaved source hints updated' in lines
    assert 'Native undo and redo restored both source and notes.' in lines
    assert 'One explicit translation supplement preserved the original' in lines
    assert 'Both styles previewed, edited, saved and reopened' in lines
    assert 'Guide draft preview, checked references, save, local recovery and undo passed.' in lines
    assert 'Inline selection, answer, project draft, local reload and code marker verified.' in lines
    assert 'Both lines recovered' in lines
    assert 'Original comment restored exactly after reload.' in lines
    code=run/'pair-result' 
    assert 'One synthetic thread, seven scripted turns.' in lines and 'Restored map status' in lines
    assert 'Reselected after a follow-up.' in lines and 'Delete started unchecked. One synthetic thread, ten scripted turns before resume.' in lines
    assert 'Zero new threads, one additional scripted turn.' in lines and 'Ungranted verify refused.' in lines
    assert 'Unread edit refused, then one checked edit reached the IDE.' in lines
    assert 'PAIR arrived as application context.' in lines
    assert 'Manual reconnect sent nothing.' in lines and 'Changed draft during resume. No delayed send.' in lines
    assert "Compared the verified previous price rule" in lines
    assert 'Ordinary file and test question delivered verbatim.' in lines
    assert 'Continue used the same binding without resuming an edit.' in lines
    assert all((run/f'chat-{width}.png').is_file() for width in [206,252,360,460])
    assert (run/'guide-hover.png').is_file()
    if app=='PyCharm':
        assert (code/'boundary.py').read_text('utf8').strip()=='def five(): return 33'
        assert (code/'main.py').read_text('utf8').strip()=="from price import total\nprint(total(5))"
        assert (code/'price.py').read_text('utf8').strip()=="def total(count):\n    return count * 7 - (2 if count >= 5 else 0)"
        out=subprocess.check_output([sys.executable,'-I','-B','-c','import sys;sys.path.insert(0,".");import main,price,boundary;assert boundary.five()==33;print(*[price.total(n) for n in [4,5,6,10]])'],cwd=code,text=True)
    else:
        assert (code/'Boundary.java').read_text('utf8').strip()=='class Boundary { static int five() { return 33; } }'
        assert (code/'Main.java').read_text('utf8').strip()=="class Main {\n    public static void main(String[] args) {\n        System.out.println(Price.total(5));\n    }\n}"
        assert (code/'Price.java').read_text('utf8').strip()=="class Price {\n    static int total(int count) {\n        return count * 7 - (count >= 5 ? 2 : 0);\n    }\n}"
        (code/'CheckPrices.java').write_text('class CheckPrices { public static void main(String[] args){if(Boundary.five()!=33)throw new AssertionError();Main.main(args);for(int n:new int[]{4,5,6,10}) System.out.println(Price.total(n));} }',encoding='utf8')
        subprocess.run([java/'javac.exe','-J-XX:ActiveProcessorCount=2','-proc:none','CheckPrices.java','Price.java','Main.java','Boundary.java'],cwd=code,check=True)
        out=subprocess.check_output([java/'java.exe','-XX:ActiveProcessorCount=2','-cp','.','CheckPrices'],cwd=code,text=True)
    assert out.split()==['33','28','33','40','68'],out
    print(app,'Offline fixture PASS. Product classes identical. Entry 33. Boundary checks 4 / 5 / 6 / 10 -> 28 / 33 / 40 / 68.')
    (dest/(app+'.txt')).write_text('Synthetic Codex transport. Isolated IDE. No model or account used by the plugin.\n'+lines+'Class files identical to final JAR. Entry = 33. Quantities 4, 5, 6, 10 -> 28, 33, 40, 68.\n',encoding='utf8')
for arg in sys.argv[3:]:
    verify(*arg.split('='))
