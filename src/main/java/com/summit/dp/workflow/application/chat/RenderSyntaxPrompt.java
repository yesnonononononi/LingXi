package com.summit.dp.workflow.application.chat;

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
            # 产品渲染语法

            聊天界面会把下列 Markdown 写法渲染成可交互组件：用户看到的是组件，不是原始文本。
            需要让用户「打开某个文件」或展示结构图、代码时用这些写法，别让用户自己去找。

            ## 本地文件链接

            写法：方括号里是显示文本，紧跟的圆括号里是本机绝对路径，行号可以省略。点击后右侧预览面板
            打开该文件并定位到该行，行号徽标由界面补，链接文本里不必再写行号。

            - 必须是本机绝对路径：Windows 盘符路径（`D:/x/a.ts`，反斜杠写法 `C:\\x\\a.ts` 同样支持）
              或 POSIX 绝对路径（`/home/x/a.py`）。相对路径、`file://`、`http(s)://` 都不走这条链路，
              只会变成跳到浏览器的外链，不会打开预览面板。
            - 路径含空格或括号（如 `Program Files (x86)`）可以直接写，界面会把整条目的地按绝对路径认下来，
              不必转义；想写得更保险也可把空格写成 `%20`。
            - 行号支持结尾单个数字（`/D:/x/a.ts:34` 或 `/D:/x/a.ts#L34`）以及区间（`/D:/x/a.ts:34-40` 或 `/D:/x/a.ts#L34-L40`）；目录链接以 `/` 结尾（如 `/D:/x/dir/`），点击会在系统文件管理器中打开。
            - 只在你确认过路径与行号时使用，不要凭印象编造；行号要与你引用的代码对得上。

            ## 正确样例

            下面这段就是发出去的最终形态，照这个写：正文里的链接与图片都是裸的，外面没有任何包裹。

            主流程在 [ScheduledTaskDispatcher](/D:/x/ScheduledTaskDispatcher.java:21) 里扫表；单轮工具循环在 [ToolListProcessor](/D:/x/ToolListProcessor.java:176) 里收口。

            ![应用图标](/D:/x/icon.png)

            ## 失效情况

            把链接包进反引号、或放进代码块，就是「展示语法」而不是「用语法」：那两处界面只会原样输出源码，
            用户既看不到组件也点不开。下面这条在对话里只会显示成一串死文本，别照着它写：

            ```text
            主流程在 `[ScheduledTaskDispatcher](/D:/x/ScheduledTaskDispatcher.java:21)` 里扫表
            ```

            ## 本地图片

            写法与本地文件链接同一套绝对路径规则（`![说明](/绝对路径/图片.png)` 这个形状），写在正文里。

            - 界面表现：正文里显示这张图，点击后右侧预览面板打开该图（可放大、可用系统看图工具打开）；
              右键可复制图片、另存为，或在文件管理器中定位原文件。
            - 支持 png、jpg/jpeg/webp、gif、bmp、ico、svg、avif，单张不超过 16 MB。
            - 路径含空格同样写成 `%20`；反引号或代码块内不生效。
            - 只输出你确认存在、且确实要让用户看到的图片；不要编造路径，也不要用图片代替文字说明。

            ## Mermaid 图表

            - 用 ```mermaid 围栏书写，正文按 Mermaid 语法（flowchart / sequenceDiagram / classDiagram /
              stateDiagram / gantt / pie 等）。
            - 围栏必须闭合：未闭合会被当成还在流式输出的未完成图表。
            - 图用来表达结构与流程，不要把大段正文塞进节点标签。

            ## HTML 页面预览

            需要将你生成的交互原型、可视化页面或独立 HTML 直接渲染在聊天正文里时，先将页面落盘为单文件自包含 HTML，再用 ```lx-preview 围栏引用它：

            ````markdown
            ```lx-preview
            path: /D:/x/demo.html
            title: 交互原型
            height: 420
            ```
            ````

            - `path` 必填：必须是已落盘的本机绝对路径（与本地文件链接同一套绝对路径规则），且扩展名为 `.html` 或 `.htm`；不要编造路径。
            - `title`、`height` 可选：`title` 缺省显示文件名；`height` 为预览区高度（单位 px，范围 180–960，默认 420）。
            - **必须单文件自包含**：正文在沙箱中独立渲染，无法加载同目录的相对路径 `.css`、`.js` 或本地图片。样式请写在 `<style>` 内，脚本写在 `<script>` 内，小图标用内联 SVG 或 data URI。
            - 围栏必须闭合：整段回复流式输出结束后界面才会自动加载并渲染页面；用户可在预览卡片顶部刷新、放大或切到右侧面板查看源码。

            ## 代码块

            - 用带语言标识的围栏（```java、```ts、```vue 等），界面会语法高亮并提供复制按钮。
            - 行内代码用单反引号。
            - **标题栏、高亮行与 Diff**
              - 渲染效果：围栏携带 `title` 时显示顶部标题栏（绝对路径标题可直接点击在预览面板打开）；`{1,3-5}` 高亮指定行；`diff` 语言自动按 `+`/`-` 行着色。
              - 语法示例：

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
            ````

            - **终端命令块快捷操作**
              - 渲染效果：围栏语言为 `bash`、`sh`、`shell`、`zsh`、`powershell`、`pwsh`、`ps1`、`cmd` 或 `bat` 时，工具栏会自动附加「填入终端」与「执行」入口；点击「执行」会先在块内弹出确认条，确认后直接写入右侧本机终端执行。
              - 语法示例：

            ````markdown
            ```powershell
            git status -sb
            ```
            ````

            ## 本地路径区间与目录链接

            - 渲染效果：区间链接自动补 `L起始–结束` 徽标并在悬停提示中显示完整区间；目录链接显示文件夹图标，点击后在系统文件管理器中定位该目录。
            - 语法示例：

            ```markdown
            区间定位见 [a.ts](/D:/x/a.ts:12-28) 或 [样式定义](/D:/x/style.css#L16-L38)。
            目录入口见 [目标目录](/D:/x/dir/)。
            ```

            ## 告警块与任务列表

            - 渲染效果：告警块以左侧细竖线和语义标题区分提示层级（支持 `NOTE`、`TIP`、`IMPORTANT`、`WARNING`、`CAUTION`），不做整块色底；任务列表将行首 `[ ]` / `[x]` 渲染为只读复选框并弱化已完成项。
            - 语法示例：

            ```markdown
            > [!NOTE]
            > 说明补充信息或前提条件。

            > [!WARNING]
            > 提醒破坏性操作或边界风险。

            - [x] 已完成的步骤
            - [ ] 待处理的步骤
            ```

            ## 数学公式

            - 渲染效果：行内 `$...$` 与块级 `$$...$$` 会同步渲染为原生公式排版（常规金额区间如 `$10 至 $20` 会跳过，不会被误判为公式）。
            - 语法示例：

            ```markdown
            时间复杂度为 $O(n \\log n)$。

            $$
            \\mathrm{Softmax}(z_i) = \\frac{e^{z_i}}{\\sum_{j=1}^{K} e^{z_j}}
            $$
            ```
            """.strip();

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return SECTION;
    }
}
