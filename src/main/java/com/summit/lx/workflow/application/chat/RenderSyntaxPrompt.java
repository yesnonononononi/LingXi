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

            The chat UI renders the Markdown patterns below into interactive components: the user sees components rather than raw text.
            Use these patterns whenever you want the user to open a file or view a diagram or code instead of searching manually.
            Each type is given as "Description + Example"—follow the examples. Links and images in the examples are bare, with no outer wrapper.

            ## Local File Links

            **Description**: Put the display text in square brackets and the local absolute path with optional line numbers in the immediately following parentheses. Clicking opens the file in the right-side preview panel at that line.
            The UI adds the line badge automatically, so do not repeat line numbers in the link text. Only local absolute paths are recognized: Windows drive paths
            (`D:/x/a.ts`; backslashes such as `C:\\x\\a.ts` are also supported) or POSIX paths (`/home/x/a.py`). Paths containing spaces or parentheses
            (such as `Program Files (x86)`) may be written directly or with `%20` for spaces. Line numbers support single lines (`:34`, `#L34`) and ranges
            (`:34-40`, `#L34-L40`); range links automatically display an `Lstart–end` badge and show the full range on hover. Directory links end with `/`
            (such as `/D:/x/dir/`), display a folder icon, and reveal the directory in the OS file manager when clicked. Use only paths and line numbers you have verified—
            do not fabricate them from memory, and ensure line numbers match the code you reference.

            **Example**:

            See [a.ts](/D:/x/a.ts:12-28) or [style definitions](/D:/x/style.css#L16-L38) for range navigation.
            See [target directory](/D:/x/dir/) for directory entry.

            ## Local Images

            **Description**: Uses the same absolute-path rules as local file links, prefixed with `!` and without line numbers. The image renders inline in the message;
            clicking opens it in the right-side preview panel (zoomable and openable in the system image viewer); right-clicking allows copying, saving as, or revealing
            the original file in the file manager. Supported formats: png, jpg/jpeg, webp, gif, bmp, ico, svg, avif, up to 16 MB each; encode spaces as `%20`.
            Does not activate inside backticks or code blocks. Only output images you have verified exist and genuinely want the user to see; do not fabricate paths
            or use images to replace text explanations.

            **Example**:

            ![UI preview](/D:/x/ui.png)

            ## Mermaid Diagrams

            **Description**: Use a ```mermaid fenced block with standard Mermaid syntax (flowchart / sequenceDiagram / classDiagram /
            stateDiagram / gantt / pie, etc.). The fence must be closed; an unclosed fence is treated as an incomplete diagram still streaming.
            Use diagrams to express structure and flow rather than stuffing long paragraphs into node labels.

            **Example**:

            ````markdown
            ```mermaid
            flowchart LR
              A[Query] --> B[Retrieve] --> C[Answer]
            ```
            ````

            ## HTML Page Preview

            **Description**: To render an interactive prototype, visualization page, or standalone HTML directly inside the chat message, first write a single-file self-contained
            HTML to disk, then reference it with a ```lx-preview fence. `path` is required: an existing local absolute path on disk (same absolute-path rules as local file links)
            with a `.html` or `.htm` extension—do not fabricate paths. `title` and `height` are optional (`title` defaults to the filename; `height` is the preview height in px,
            range 180–960, default 420). The HTML must be single-file self-contained: it renders inside an isolated sandbox and cannot load relative `.css`, `.js`, or local images
            from the same directory—put CSS in `<style>`, scripts in `<script>`, and small icons as inline SVG or data URIs. The fence must be closed: the UI loads and renders
            the page automatically after the message finishes streaming, and the user can refresh, enlarge, or inspect the source in the right-side panel from the preview card header.

            **Example**:

            ````markdown
            ```lx-preview
            path: /D:/x/demo.html
            title: Interactive Prototype
            height: 420
            ```
            ````

            ## Code Blocks

            **Description**: Use fenced code blocks with a language identifier (e.g., `java`, `ts`, `vue`) for syntax highlighting and a copy button; use single backticks for inline code.
            Fences support title bars and highlighted lines: `title="absolute path"` displays a top title bar (an absolute-path title is clickable to open in the preview panel),
            `{3-5}` highlights specified lines, and `diff` highlights `+`/`-` lines. When the language is `bash`, `sh`, `shell`, `zsh`, `powershell`, `pwsh`, `ps1`, `cmd`, or `bat`,
            the toolbar automatically adds "Fill Terminal" and "Run" actions: clicking "Run" shows an inline confirmation bar before sending the command to the right-side local terminal.

            **Example**:

            ````markdown
            ```ts title="/D:/x/a.ts" {3-5}
            export function parseLocalFileLink(raw: string) {
              return raw.trim();
            }
            ```

            ```diff
            - return oldValue;
            + return newValue;
            ```

            ```powershell
            git status -sb
            ```
            ````

            ## Alerts and Task Lists

            **Description**: Alert blocks use semantic headers such as `> [!NOTE]` (supports NOTE, TIP, IMPORTANT, WARNING, CAUTION) rendered with a thin left accent bar
            rather than a full colored background. Task lists render leading `- [ ]` / `- [x]` items as read-only checkboxes and dim completed items.

            **Example**:

            ````markdown
            > [!NOTE]
            > Supplementary context or prerequisites.

            > [!WARNING]
            > Destructive operations or boundary risks.

            - [x] Completed step
            - [ ] Pending step
            ````

            ## Math Formulas

            **Description**: Inline `$...$` and block `$$...$$` formulas render natively; ordinary currency ranges (such as $10 to $20)
            are skipped and not mistaken for formulas.

            **Example**:

            Time complexity is $O(n \\log n)$.

            $$
            \\mathrm{Softmax}(z_i) = \\frac{e^{z_i}}{\\sum_{j=1}^{K} e^{z_j}}
            $$

            ## Valid Example

            In the final emitted message, links and images in prose are bare with no outer wrapper.

            The main flow scans tables in [ScheduledTaskDispatcher](/D:/x/ScheduledTaskDispatcher.java:21); the single-turn tool loop finishes in [ToolListProcessor](/D:/x/ToolListProcessor.java:176).

            ![App icon](/D:/x/icon.png)

            ## Invalid Cases

            Wrapping a link in backticks or placing it inside a code block demonstrates syntax rather than using it: the UI outputs raw text and the user can neither see the component
            nor click it. The line below renders only as dead text—do not write like this. Relative paths, `file://`, and `http(s)://` behave similarly as external browser links
            and will not open the preview panel.

            ```text
            The main flow scans tables in `[ScheduledTaskDispatcher](/D:/x/ScheduledTaskDispatcher.java:21)`
            ```
            """.strip();

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return SECTION;
    }
}
