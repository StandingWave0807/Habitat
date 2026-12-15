package habitat;

/** Runs with either IDE SDK on the class path; no project, network or model required. */
public final class StreamTest {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static void split(String message, String code) {
        // Every possible two-boundary partition including empty chunks.
        for (int i = 0; i <= message.length(); i++) {
            for (int j = i; j <= message.length(); j++) {
                LiveEdit.Frame stream = new LiveEdit.Frame();
                stream.accept(message.substring(0, i));
                check(code.startsWith(stream.text()), "unexpected first prefix at " + i);
                stream.accept(message.substring(i, j));
                check(code.startsWith(stream.text()), "unexpected prefix at " + i + "," + j);
                stream.accept(message.substring(j));
                check(stream.complete() && code.equals(stream.text()), "incorrect final code at " + i + "," + j);
            }
        }
    }

    private static void offsets() {
        int lost = Integer.MIN_VALUE;
        check(LiveEdit.shiftFor(6, 4, 0, 0, 5) == 5, "prefix insertion");
        check(LiveEdit.shiftFor(6, 4, 1, 5, 1) == -4, "prefix deletion");
        check(LiveEdit.shiftFor(6, 4, 6, 0, 2) == 2, "left boundary");
        check(LiveEdit.shiftFor(6, 4, 10, 0, 3) == 0, "right boundary");
        check(LiveEdit.shiftFor(6, 4, 11, 1, 0) == 0, "suffix deletion");
        check(LiveEdit.shiftFor(6, 4, 6, 4, 4) == lost, "exact replacement");
        check(LiveEdit.shiftFor(6, 4, 7, 0, 1) == lost, "interior insertion");
        check(LiveEdit.shiftFor(6, 4, 0, 7, 0) == lost, "crosses left");
        check(LiveEdit.shiftFor(6, 4, 8, 5, 0) == lost, "crosses right");
        check(LiveEdit.shiftFor(6, 0, 6, 0, 1) == lost, "same empty insertion point");
    }

    public static void main(String[] args) {
        split("说明\n<<<CODE>>>    if i < 3:\r\n        print('📚')\r\n<<<END>>>\n尾注",
                "    if i < 3:\n        print('📚')\n");
        split("<<<CODE>>>\tif a << 2 > b:\n    return a  <<<END>>>", "\tif a << 2 > b:\n    return a  ");
        split("<<<CODE>>>x = '<'<<<END>>><<<CODE>>>ignored<<<END>>>", "x = '<'");
        split("<<<CODE>>>\n  a\r  b\n<<<END>>>", "\n  a\n  b\n");
        LiveEdit.Frame stream = new LiveEdit.Frame();
        stream.accept("只给说明");
        check(stream.text().isEmpty() && !stream.complete(), "without opening marker");
        stream.accept("<<<CODE>>>    x = ");
        check("    x = ".equals(stream.text()) && !stream.complete(), "live text before end");
        stream.accept("1<<<EN");
        check("    x = 1".equals(stream.text()) && !stream.complete(), "incomplete end");
        stream.accept("D>>> explanation");
        check("    x = 1".equals(stream.text()) && stream.complete(), "end and explanation");
        LiveEdit.Frame bad = new LiveEdit.Frame();
        bad.accept("<<<CODE>>>abc<<<C");
        bad.accept("ODE>>>xyz<<<END>>>");
        check(!bad.complete() && bad.text().equals("abc"), "nested marker");
        LiveEdit.Frame fenced = new LiveEdit.Frame();
        fenced.accept("<<<CODE>>>`");
        fenced.accept("``python\nx = 1\n```<<<END>>>");
        check(!fenced.complete() && fenced.text().isEmpty(), "Markdown fence");
        LiveEdit.Frame large = new LiveEdit.Frame();
        large.accept("<<<CODE>>>" + "a".repeat(120001) + "<<<END>>>");
        check(!large.complete(), "payload limit");
        offsets();
        System.out.println("LiveEdit decoder + offsets OK, " + checks + " checks");
    }
}
