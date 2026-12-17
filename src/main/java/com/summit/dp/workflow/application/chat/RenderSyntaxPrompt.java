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
            - 行号只认结尾的单个数字（`/D:/x/a.ts:34` 的 `:34`）：`#L34`、`:L34`、区间 `:34-40` 都不认，
              写了会落到错位置。
            - 只在你确认过路径与行号时使用，不要凭印象编造；行号要与你引用的代码对得上。

            ## 正确样例

            下面这段就是发出去的最终形态，照这个写：正文里的链接与图片都是裸的，外面没有任何包裹。

            主流程在 [ScheduledTaskDispatcher](/D:/Code/LingXi/src/main/java/com/summit/dp/workflow/application/scheduled/ScheduledTaskDispatcher.java:21) 里扫表；单轮工具循环在 [ToolListProcessor](/D:/Code/LingXi/src/main/java/com/summit/dp/tools/application/service/ToolListProcessor.java:176) 里收口。

            ![应用图标](/D:/Code/LingXi/frontend/public/favicon.png)

            ## 失效情况

            把链接包进反引号、或放进代码块，就是「展示语法」而不是「用语法」：那两处界面只会原样输出源码，
            用户既看不到组件也点不开。下面这条在对话里只会显示成一串死文本，别照着它写：

            ```text
            主流程在 `[ScheduledTaskDispatcher](/D:/Code/LingXi/src/main/java/com/summit/dp/workflow/application/scheduled/ScheduledTaskDispatcher.java:21)` 里扫表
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

            ## 代码块

            - 用带语言标识的围栏（```java、```ts、```vue 等），界面会语法高亮并提供复制按钮。
            - 行内代码用单反引号。
            """.strip();

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return SECTION;
    }
}
