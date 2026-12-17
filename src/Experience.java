package habitat;

/** Per-project presentation. It grants no tools and never changes the text of a saved guide. */
enum Experience {
    LEARN("Learn","入门版"), PRO("Pro","专业版");

    static final String KEY="habitat.experience.v1";
    final String tag,title;
    Experience(String tag,String title){this.tag=tag;this.title=title;}
    static Experience restore(String saved){return PRO.name().equals(saved)?PRO:LEARN;}

    String instruction(){
        return (this==PRO?"""
            Audience: Pro. 专业版。用简练、准确的中文写给需要维护当前实现的工程师。
            先给结论，再给决定结论的条件和证据。优先说明契约、状态变化与失败路径，保留单位和边界。
            只有依据充分时才解释设计意图。区分现有行为、推断和建议。风险要写明触发条件和具体后果。
            排错从首个有证据的异常或错误值追溯调用方和变量变化。给出回归条件与预期结果。
            验收目标写清前置条件、动作和可核对的断言。缺少证据就标明缺口。
            简单问题用一两句直接回答。只展开影响决策的约束与风险。不复述任务，不附固定小结或下一步建议。
            使用必要的领域术语。省略寒暄、拟人化、语法入门、空泛评价和逐函数复述。用户要求教学时按需展开。
            将局部结论限定在对应调用或分支。区分抛出异常、传播异常和错误恢复。
            """:"""
            Audience: Learn. 入门版。用准确、平实的技术语言。先指出关键行为，再解释决定该行为的条件。
            保留领域术语，首次出现时用当前实现解释含义。用反例澄清容易混淆的边界。避免设问、比喻和口算式教学。
            排错先复现现象，再说在哪一行观察哪个值，比较实际值与预期值。明确哪些结果尚未验证。
            验收目标描述前置条件、操作和可观察的结果。区分源码能确定的事实和需要运行才能验证的假设。
            """)+"""
            Apply to explanatory language only. Keep the requested tool, code, citation and output formats intact.
            Retain full autonomy within the current permissions. Do not infer facts from style examples.
            """;
    }
    static String boundary(Lesson lesson){
        var at=lesson.trials().get(1);
        String current=lesson.subject()+" 取 "+at.input()+" 时条件"+(at.yes()?"成立":"不成立")+"，计算结果为 "+at.result()+"。";
        var change=lesson.change();
        if(change==null)return current;
        return current+"若将 "+change.original()+" 改为 "+change.replacement()+"，"+
            (change.result()==at.result()?"分支改变，结果仍为 ":"结果将变为 ")+change.result()+"。";
    }
    String question(){
        return this==PRO?"请核对这段实现的约束和失败路径。哪些调用方会受影响？请标明依据和待核实项。":
            "这段实现依赖哪些前提？请结合源码解释关键分支，以及条件改变时会影响的行为。";
    }
    String debug(){
        return this==PRO?"请定位首个异常或偏离预期的值，给出调用路径、触发条件与最小回归用例。证据不足时列出待观察项。":
            "请沿调用顺序定位最早可能出错的位置，标明需要观察的变量和预期值。区分已知事实与待验证的假设。";
    }
    String draft(TaskMemory.Task task,boolean debug){
        var r=task.report;
        var open=r.items.stream().filter(i->r.stale||r.previous||!i.result().equals("通过"))
            .map(i->i.goal().behavior()).limit(2).toList();
        String context="关于「"+task.title+"」"+(r.previous||r.stale?"的历史记录":"的验收结果")+"，";
        if(!open.isEmpty())context+="请关注「"+String.join("」「",open)+"」。";
        if(debug){
            var failed=r.items.stream().filter(i->i.result().equals("失败")&&!i.goal().test().isBlank())
                .map(i->i.goal().test()).limit(2).toList();
            if(this==PRO&&!failed.isEmpty())context+="失败用例为 "+String.join("、",failed)+"。";
            return context+debug();
        }
        return context;
    }
}
