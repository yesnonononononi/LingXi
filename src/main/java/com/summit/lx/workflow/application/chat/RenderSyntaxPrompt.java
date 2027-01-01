package com.summit.lx.workflow.application.chat;

import org.springframework.stereotype.Component;

/**
 * 产品自定义的 Markdown 渲染语法说明：告诉模型「界面会把哪些写法渲染成可交互组件」。
 *
 * <p>这些语法是前后端共同约定的契约，不是可以随场景自由发挥的文案：前端
 * {@code utils/localFileLink.ts} 决定哪条链接算本地文件，{@code utils/markdown.ts} 决定
 * Mermaid 围栏与代码块怎么渲染。所以本段只在这里维护一份，模型侧要能照着写出来。</p>
 *
 * <p>它单独成段而不是塞进 {@code lingxi.system-prompt}：那段是用户可改的 Agent 工作规范，
 * 这段是产品能力说明 —— 混在一起后，改工作规范的人会顺手删掉产品的渲染契约。</p>
 */
@Component
public class RenderSyntaxPrompt {

    /**
     * 渲染语法段。改动时同步 {@code RenderSyntaxPromptTest} 与前端 {@code tests/renderSyntaxSample.test.ts}：
     * 「正确样例」那块正文两边逐字相同，只改一边会红。
     *
     * <p>去尾换行：本段要参与 {@code String.join("\n\n", ...)}，带着自己的尾换行会多出一个空行。</p>
     *
     * <p>公开常量是为了让跨包的提示词契约测试引用同一份文本，而不是各自复制一份字符串。</p>
     *
     * <p>样例必须裸写：这是唯一一处让模型「看见」正确形态的地方。包进反引号就是在示范错形态，
     * 模型会照抄那个形状，正文就变成死源码。要展示失效写法时只能放进围栏，围栏本来就是示语法位置。</p>
     */
    public static final String SECTION = """
            # Product Rendering Syntax

            The chat UI renders these patterns into components; write the shapes bare, never inside backticks.

            ## Local File Links

            Display text in square brackets, the absolute path with optional line numbers in the parentheses that follow; clicking opens the file in the right-side preview panel at that line. Absolute paths only, drive (`D:/x/a.ts`) or POSIX (`/home/x/a.py`); encode spaces as `%20`. Line numbers `:12`, `:12-28`, `#L16-L38`; a trailing slash links a directory. Use only paths you verified; never fabricate them.

            ## Local Images

            The same absolute-path rules prefixed with `!`, no line numbers; rendered inline, clicking opens the preview panel, right-clicking copies or reveals. png, jpg/jpeg, webp, gif, bmp, ico, svg, avif, up to 16 MB; never show an image you have not verified.

            ## Mermaid Diagrams

            A closed ```mermaid fence (flowchart, sequenceDiagram, classDiagram, stateDiagram, gantt, pie); an unclosed fence reads as still streaming.

            ## Code Blocks

            A fence with a language id (`java`, `ts`, `vue`) gets highlighting and a copy button; fences accept `title="absolute path"` (clickable title bar), `{3-5}` line highlights and `diff`. bash, powershell and cmd fences add a Run button that confirms once and runs the command in the local terminal.

            ## Alerts, Tasks, Math

            `> [!NOTE]` blocks (NOTE, TIP, IMPORTANT, WARNING, CAUTION) and `- [ ]` / `- [x]` task lists; `$O(n \\log n)$` inline and `$$...$$` block math; currency ranges like $10 to $20 stay text.

            ## Valid Example

            The main flow scans tables in [ScheduledTaskDispatcher](/D:/x/ScheduledTaskDispatcher.java:21); the single-turn tool loop finishes in [ToolListProcessor](/D:/x/ToolListProcessor.java:176).

            ![App icon](/D:/x/icon.png)

            ## Invalid Cases

            Backticks or a fence around a link demonstrates syntax instead of using it, so the user sees dead source; show wrong forms only inside a ```text fence. Relative paths, `file://` and `http(s)://` become ordinary browser links.
            """.strip();

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return SECTION;
    }
}
