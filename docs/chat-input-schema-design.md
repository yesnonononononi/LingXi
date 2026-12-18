# 对话输入 Schema 与策略格式化器实施设计

> 适用仓库：`D:\Code\LingXi`  
> 目标：将**代码行评论（`code_review`）**与**图片截取评论（`image_review`）**统一收口为 `ChatCommand` 上的强类型语义 Schema；通过策略格式化器在 `RequestPreparer` 中统一生成「喂给模型的 Prompt + 有序图片列表」；并通过数据库 `CLOB` JSON 列持久化归档态 Schema，由 `SessionMessageVO` 直接下发前端渲染，彻底解除对纯文本正则反解的耦合。

## 1. 现状与改造边界

当前 `LineReviewService` 先调用 `LineReviewPrompt.render(review)` 拼成纯文本塞入 `ChatCommand.input`，前端再在 `frontend/src/utils/userMessageParts.ts` 通过正则按行反解为 `UserLineReviewItem[]`。

引入图片评论后该方案不再适用：
- 图片评论包含「主图引用 + N 张裁剪图引用 + 归一化选区 + 评论正文」，无法无损塞入纯文本。
- Prompt 措辞演进不应影响历史消息的前端渲染。
- 排队任务（`pending_task`）与消息重发（Resend）需要无损还原结构化图文绑定。

本次改造遵循以下原则：
1. **存语义，不存样式**：Schema 只保存业务事实与稳定附件引用，不存像素尺寸、颜色、文案模板或模式标签。
2. **一处归档，双端复用**：主图与裁剪图在格式化阶段统一落盘至 `SessionAttachmentStore`，生成的 `attachmentId` 同时服务模型组装、历史回放和消息重发。
3. **防止重复渲染**：图片评论关联的主图与裁剪图字节存放在 `SessionAttachmentStore`，但**不写入 `SessionMessage.attachments`**，避免气泡内重复渲染普通图片缩略图。
4. **向后兼容**：存量消息 `input_schemas` 为 `NULL` 时，前端自动降级走现有 `parseUserMessageParts(vo.text)` 解析。

## 2. 数据流总览

```text
前端 / LineReviewController
        │  自由文本 input + 结构化 inputSchemas（JSON）
        ▼
   ChatCommand (新增 List<ChatInputSchema> inputSchemas)
        │
        ├── [会话空闲] ──▶ RequestPreparer.buildUserMessage(...)
        │                        │
        │                        ▼
        │            ChatInputSchemaFormatter（按 Schema 类型分发策略）
        │            ├── CodeReviewFormatterStrategy  ──▶ 代码评论 Prompt 文本
        │            └── ImageReviewFormatterStrategy ──▶ 归档主图/裁剪图 + 图文序号 Prompt + 有序 Image 列表
        │                        │
        │                        ▼ 汇总校验（ensureImageCount + ChatInputRules.check）
        │            BuiltUserMessage
        │            ├── modelEntity       (finalModelText + modelImages → 喂给模型)
        │            ├── displayEntity     (仅用户自由文本 displayInput → 气泡正文)
        │            ├── attachments       (仅普通文档/图片附件，不含评论图)
        │            └── persistedSchemas  (draftImageId 已替换为 attachmentId → 落库 & 下发 VO)
        │
        └── [会话忙碌入队] ──▶ pending_task.input_schemas (CLOB JSON)
                                 │ 派发时由 PendingTaskDispatcher 还原回 ChatCommand.inputSchemas
                                 ▼
                              同上流程
```

## 3. 后端 Schema 定义（Java）

新建包：`com.summit.dp.workflow.application.chat.schema`

### 3.1 `ChatInputSchema`（顶层封闭接口）

```java
package com.summit.dp.workflow.application.chat.schema;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = CodeReviewSchema.class, name = "code_review"),
        @JsonSubTypes.Type(value = ImageReviewSchema.class, name = "image_review")
})
public sealed interface ChatInputSchema permits CodeReviewSchema, ImageReviewSchema {
    String type();
}
```

### 3.2 `CodeReviewSchema`（代码行评论）

对齐现有 `ValidatedLineReview`（`workflow/application/linereview/ValidatedLineReview.java`）：

```java
public record CodeReviewSchema(
        String absolutePath,
        List<Item> items
) implements ChatInputSchema {

    public CodeReviewSchema {
        items = items == null ? List.of() : List.copyOf(items);
    }

    @Override
    public String type() {
        return "code_review";
    }

    /** 区间两端均含、1 起；code.size() == end - start + 1 */
    public record Item(int start, int end, List<String> code, String comment) {
        public Item {
            code = code == null ? List.of() : List.copyOf(code);
        }
    }
}
```

### 3.3 `ImageReviewSchema`（图片截取评论）

前端工作台仅保留**自由拖拽框选**（已移除「原点方裁」与像素尺寸展示），Schema 只保存图片引用、归一化选区与评论正文：

```java
public record ImageReviewSchema(
        ImageRef primaryImage,
        List<Item> items
) implements ChatInputSchema {

    public ImageReviewSchema {
        items = items == null ? List.of() : List.copyOf(items);
    }

    @Override
    public String type() {
        return "image_review";
    }

    /**
     * 图片引用：提交态传 draftImageId（草稿目录），归档/落库/重发态只保留 attachmentId（会话持久附件）。
     * 二选一非空；name 仅用于展示。
     */
    public record ImageRef(String draftImageId, String attachmentId, String name) {}

    /** 归一化选区坐标 [0, 1]，仅用于气泡主图叠加 01/02 标号框，不进入模型 Prompt */
    public record NormalizedRect(double x, double y, double w, double h) {}

    public record Item(ImageRef cropImage, NormalizedRect rect, String comment) {}
}
```

校验约束：
- `primaryImage` 必填；`items` 至少 1 条且单主图场景受全局 `SessionMessage.MAX_IMAGE_COUNT`（当前 9）约束（即 `普通图 + 主图 + 裁剪图数量 <= 9`，单主图最多 8 条评论）。
- `rect` 四个分量需在 `[0, 1]` 范围内，且 `w > 0 && h > 0`、`x + w <= 1.001`、`y + h <= 1.001`（容忍浮点误差）。
- `comment` 去两端空白后不能为空。

## 4. `ChatCommand` 与 `ChatController` 接入

### 4.1 `ChatCommand`

文件：`src/main/java/com/summit/dp/workflow/application/chat/ChatCommand.java`

在保持既有构造方法向后兼容的基础上，新增组件 `List<ChatInputSchema> inputSchemas`：

```java
@Builder
public record ChatCommand(
        String input,
        Target target,
        SubmitMode mode,
        Attachments attachments,
        List<ChatInputSchema> inputSchemas,
        String commandId
) {
    public ChatCommand {
        target = target == null ? Target.empty() : target;
        attachments = attachments == null ? Attachments.empty() : attachments;
        inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
    }
}
```

既有 9 参、10 参构造函数补充默认传 `List.of()`，确保测试和旧调用点无需全量改写。

### 4.2 `ChatRequest` / `ChatController`

文件：
- `src/main/java/com/summit/dp/workflow/api/request/ChatRequest.java`
- `src/main/java/com/summit/dp/workflow/api/controller/ChatController.java`

`POST /a/completion` 与 `POST /a/completion/commands` 当前均使用 `consumes = MediaType.MULTIPART_FORM_DATA_VALUE` + `@ModelAttribute ChatRequest`。Spring `@ModelAttribute` 无法直接反序列化多态 `List<ChatInputSchema>`，因此：
- 在 `ChatRequest` 中新增可选字段 `String inputSchemas`（JSON 数组字符串）。
- 在 `ChatController#command(...)` 中用 `ObjectMapper` 解析为 `List<ChatInputSchema>`；空串或 `null` 视为 `List.of()`；非法 JSON 抛 `ClientException("inputSchemas 格式不合法")`。

### 4.3 `LineReviewService` 改造

文件：`src/main/java/com/summit/dp/workflow/application/linereview/LineReviewService.java`

不再预先调用 `LineReviewPrompt.render(review)` 拼成 `input`，改为：
1. `ValidatedLineReview review = validator.validate(request);`
2. 构造 `CodeReviewSchema`（直接映射 `absolutePath` 和 `ResolvedComment`）。
3. 将 `input` 置为 `""`、`inputSchemas` 置为 `List.of(codeReviewSchema)` 交给 `chatService.acceptCommand(...)`。
4. 保留 `LineReviewPrompt` 工具类，供 `CodeReviewFormatterStrategy` 复用渲染规则（长度上限检查统一移至 `RequestPreparer` 格式化之后）。

## 5. 输入 Schema 格式化器（策略模式）

新建包：`com.summit.dp.workflow.application.chat.schema.formatter`

### 5.1 策略接口

```java
public interface InputSchemaFormatterStrategy<T extends ChatInputSchema> {

    Class<T> schemaType();

    FormattedSchemaSegment format(T schema, FormatContext ctx);

    record FormatContext(long sessionId, int imageStartIndex) {}

    record FormattedSchemaSegment(
            String modelText,
            List<Image> modelImages,
            ChatInputSchema persistedSchema
    ) {}
}
```

> 说明：不再返回 `storedAttachments`（或仅在内部调用 `sessionAttachments.store` 完成落盘），确保评论图片不会进入 `SessionMessage.attachments` 通用附件展示区。

### 5.2 `CodeReviewFormatterStrategy`

- 调用 `LineReviewPrompt.render(...)` 生成与现有完全一致的代码行评论 Markdown 块。
- `modelImages` 返回 `List.of()`。
- `persistedSchema` 原样返回 `CodeReviewSchema`。

### 5.3 `ImageReviewFormatterStrategy`

- 按顺序解析 `primaryImage` 和 `items[0..n-1].cropImage`：
  - 若 `attachmentId` 非空：直接从 `SessionAttachmentStore.readBytes(sessionId, attachmentId)` 读取字节（支持重发与排队派发）。
  - 若 `draftImageId` 非空：通过 `ChatImageResolver` 读取草稿图字节，校验 MIME（`UploadRules.requireSupportedImage`），调用 `sessionAttachments.store(...)` 归档为持久化 `attachmentId`。
  - 任一图片已失效时抛 `ClientException("图片已失效，请重新上传")`；严禁静默丢图。
- `modelImages` 严格按 `[主图, 裁剪图01, 裁剪图02, ...]` 顺序输出。
- `persistedSchema` 将全部 `ImageRef` 规范化为 `new ImageRef(null, attachmentId, name)`（清除临时 `draftImageId`）。
- 渲染给模型的文本（设 `base = ctx.imageStartIndex()`）：

```text
请结合以下主图片与局部裁剪评论逐条处理：

主图片（对应第 {base} 张图片）
01 {item[0].comment}（对应局部裁剪图：第 {base + 1} 张图片）
02 {item[1].comment}（对应局部裁剪图：第 {base + 2} 张图片）
```

### 5.4 编排器 `ChatInputSchemaFormatter`

- 通过构造器注入 `List<InputSchemaFormatterStrategy<?>>`，构建不可变 `Map<Class<?>, InputSchemaFormatterStrategy<?>>`。
- 按顺序遍历 `schemas`，维护 `nextImageIndex = existingImageCount + 1`，每段格式化后累加 `segment.modelImages().size()`。
- 将用户自由输入的 `baseModelText` 与各 Schema 段落用 `\n\n` 连接为 `finalModelText`（自由输入非空时放最前）。
- 返回 `FormattedResult(String finalModelText, List<Image> extraImages, List<ChatInputSchema> persistedSchemas)`。

## 6. `RequestPreparer` 集成点

文件：`src/main/java/com/summit/dp/workflow/application/chat/RequestPreparer.java`（`buildUserMessage`，约第 823–839 行）

1. 先解析普通附件图与普通文档，得到 `modelImages`、`docs.modelText()`、`docs.displayText()` 和 `allAttachments`。
2. 调用 `chatInputSchemaFormatter.format(sessionId, docs.modelText(), modelImages.size(), chatCommand.inputSchemas())`。
3. 将 `formatted.extraImages()` 追加到 `modelImages`。
4. 统一校验：
   - `UploadRules.ensureImageCount(modelImages.size())`
   - `chatInputRules.check(formatted.finalModelText())`（当 `inputSchemas` 非空时校验格式化后的最终输入长度）
   - 判空条件改为：`finalModelText` 为空 && `modelImages` 为空 && `persistedSchemas` 为空时抛 `"聊天内容不能为空"`。
5. 装配 `BuiltUserMessage`：
   - `modelEntity`：`formatted.finalModelText()` + `modelImages`
   - `displayEntity`：`docs.displayText()` + `displayImages`（**不含**格式化后的评论文本）
   - `attachments`：保持现有普通附件集合（**不含**评论图）
   - `inputSchemas`：`formatted.persistedSchemas()`（随 `pendingUserMessage` / `SessionMessage` 一起落库）
6. **识图能力校验**：沿用 `RequestPreparer` 现有基于 `modelEntity` 的识图检查，因 `image_review` 的图片已并入 `modelImages`，会自动生效。

## 7. 数据库表结构与持久化改造

### 7.1 Flyway 迁移脚本

新建：`src/main/resources/db/h2/V61__message_input_schemas.sql`

```sql
-- V61：用户消息与待发送任务结构化输入 Schema（CLOB JSON，承载代码评论与图片评论语义数据）

ALTER TABLE session_message ADD COLUMN IF NOT EXISTS input_schemas CLOB NULL;
ALTER TABLE pending_task    ADD COLUMN IF NOT EXISTS input_schemas CLOB NULL;
```

### 7.2 PO / Domain / Repository

| 层级 | 文件 | 改动 |
| :--- | :--- | :--- |
| PO | `session/infrastructure/persistence/po/SessionMessagePO.java` | 新增 `inputSchemas`（`@TableField(value = "input_schemas", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)`） |
| PO | `workflow/infrastructure/persistence/po/PendingTaskPO.java` | 同上 |
| Domain | `session/domain/model/SessionMessage.java` | 新增 `@Builder.Default private final List<ChatInputSchema> inputSchemas = List.of();` |
| Domain | `workflow/domain/pending/model/PendingTask.java` | 同上（入队保存、派发透传回 `ChatCommand.inputSchemas()`） |
| Repo | `session/infrastructure/persistence/repository/SessionMessageRepositoryImpl.java` | 参照现有 `writeAttachments` / `readAttachments` 新增 `writeInputSchemas` / `readInputSchemas`（`TypeReference<List<ChatInputSchema>>`），解析失败时打 WARN 降级为 `List.of()` |
| Repo | `workflow/infrastructure/persistence/repository/PendingTaskRepositoryImpl.java` | 同步读写 `input_schemas` |
| Resend | `workflow/application/chat/ResendTargetResolver.java` / `RequestPreparer.java` | 重发时将原消息落库的 `inputSchemas` 透传回新 `ChatCommand.inputSchemas()`；已归档 `attachmentId` 直接复用 |

> 提醒：`SessionMessageViewAssembler` 保持纯内存转换，**不持有仓储、不查库**。

## 8. 前后端接口契约

### 8.1 图片上传（复用现有接口）

前端在提交消息前，主图与每张裁剪图沿用现有草稿图上传流程获取 `draftImageId`（对应现有 `draftImageIds` 机制）。
注意：放进 `inputSchemas` 的 `draftImageId` **不要同时再重复放进 `ChatRequest.draftImageIds`**，否则同一张图会被写入两次并占用双倍槽位。

### 8.2 发送消息 / 入队请求（`POST /a/completion/commands` & `POST /a/completion`）

`multipart/form-data` 字段新增可选字段 `inputSchemas`（JSON 字符串）：

```json
[
  {
    "type": "image_review",
    "primaryImage": {
      "draftImageId": "draft_img_01",
      "name": "workflow-canvas.png"
    },
    "items": [
      {
        "cropImage": { "draftImageId": "draft_img_02" },
        "rect": { "x": 0.197, "y": 0.244, "w": 0.139, "h": 0.223 },
        "comment": "图标缩小，右侧加一个灰色小字（正在决策中）"
      }
    ]
  },
  {
    "type": "code_review",
    "absolutePath": "D:/Code/LingXi/src/main/java/.../ChatCommand.java",
    "items": [
      {
        "start": 18,
        "end": 24,
        "code": ["public record ChatCommand("],
        "comment": "这里补上 inputSchemas"
      }
    ]
  }
]
```

### 8.3 图片读取 URL（复用现有接口）

前端直接复用现有会话附件读取接口，无需新增图片下载接口：

```text
GET /session/{sessionId}/attachments/{attachmentId}
```

### 8.4 消息列表返回契约（`SessionMessageVO`）

在 `src/main/java/com/summit/dp/shared/vo/SessionMessageVO.java` 新增：

```java
private List<ChatInputSchemaVO> inputSchemas;
```

`SessionMessageViewAssembler.toVO()` 在 `case USER` 中将 `stored.getInputSchemas()` 纯内存转为 `List<ChatInputSchemaVO>`（不查库），JSON 结构如下：

```json
{
  "id": "1869000000000000001",
  "sessionId": 123,
  "type": "USER",
  "text": "帮我按下面批注改一下",
  "imageUrls": [],
  "attachments": [],
  "inputSchemas": [
    {
      "type": "image_review",
      "primaryImage": {
        "attachmentId": "a1b2c3...",
        "name": "workflow-canvas.png",
        "url": "/session/123/attachments/a1b2c3..."
      },
      "items": [
        {
          "index": 1,
          "cropImage": {
            "attachmentId": "d4e5f6...",
            "url": "/session/123/attachments/d4e5f6..."
          },
          "rect": { "x": 0.197, "y": 0.244, "w": 0.139, "h": 0.223 },
          "comment": "图标缩小，右侧加一个灰色小字（正在决策中）"
        }
      ]
    },
    {
      "type": "code_review",
      "fileName": "ChatCommand.java",
      "filePath": "D:/Code/LingXi/src/main/java/.../ChatCommand.java",
      "items": [
        {
          "start": 18,
          "end": 24,
          "code": ["public record ChatCommand("],
          "comment": "这里补上 inputSchemas"
        }
      ]
    }
  ]
}
```

### 8.5 排队快照返回契约（`PendingTaskSnapshot`）

建议同步在待发送队列项 VO 中返回 `inputSchemas`（摘要或完整结构），以便前端在「待发送队列」中展示评论数量与缩略图（若含草稿图尚未归档，可按 `draftImageId` 走草稿图预览 URL）。

## 9. 前端 UI 适配清单（后端审查通过后实施）

1. **消息气泡（`ChatMessageItem.vue`）**：
   - 当 `message.inputSchemas?.length > 0` 时，按 `type` 分派渲染：
     - `code_review`：直接把 `items` 传给现有 `<UserLineReviewSet>`，不再经 `userMessageParts.ts` 正则反解。
     - `image_review`：渲染主图（支持叠加/隐藏 `01 / 02` 选区框）+ 编号评论列表（编号、正文、右侧裁剪缩略图、点击查看大图灯箱）。
   - 当 `inputSchemas` 为空时，沿用现有 `parseUserMessageParts(message.text)` 兼容历史消息。
2. **工作台组件（按已确认原型）**：
   - 默认仅支持**自由拖拽框选**（不提供「原点方裁」切换，不展示任何像素尺寸或模式标签）。
   - 顶栏仅保留左侧文件名与右侧「清空」（无「上限选择」和「替换主图」）。
   - 缩放控件（`− 100% +`）固定悬浮于画布左下角。
   - 右侧评论栏宽度 `332px`，正文 `12px`，缩略图 `64×44px`，底部通栏「发送到对话」。
   - 遵循 LingXi 黑白灰明暗主题 Token（`frontend/src/theme/tokens.css`）。
3. **提交与额度联动**：
   - 前端按 `GET /a/completion/limits` 返回的 `maxImages`（当前 9）计算当前图片评论上限（`maxImages - 1 - 已选普通图片数`）。
   - 提交时把主图和裁剪图分别上传拿到 `draftImageId`，写入 `inputSchemas` JSON 字符串提交，**不重复放入 `draftImageIds`**。

## 10. 后端验收清单（供审查核对）

- [ ] `V61__message_input_schemas.sql` 同时覆盖 `session_message` 与 `pending_task`，且使用 `CLOB NULL` + `ADD COLUMN IF NOT EXISTS`。
- [ ] `ChatCommand` 新增 `inputSchemas` 但保持既有构造器向后兼容，无破坏性编译变更。
- [ ] `ChatRequest` + `ChatController` 支持从 `multipart/form-data` 解析多态 `inputSchemas` JSON，非法 JSON 返回明确 `ClientException`。
- [ ] `CodeReviewFormatterStrategy` 复用 `LineReviewPrompt` 逻辑，产出与改造前一致的模型文本。
- [ ] `ImageReviewFormatterStrategy` 正确归档 `draftImageId` → `attachmentId`，`modelImages` 顺序与文本中的「第 N 张图片」严格一致，且失效图片抛 `ClientException`。
- [ ] 图片评论的主图与裁剪图**不会**重复写入 `SessionMessage.attachments`。
- [ ] `RequestPreparer` 在格式化完成后统一校验 `ensureImageCount`、`chatInputRules.check` 和识图能力。
- [ ] `SessionMessageViewAssembler` 保持纯内存转换，正确装配 `SessionMessageVO.inputSchemas`（含 `/session/{sessionId}/attachments/{attachmentId}` URL）。
- [ ] 排队入队 → 派发、重发（Resend）、旧数据 `input_schemas = NULL` 三条路径均有单元测试覆盖。
- [ ] `LineReviewService` 已切至 `CodeReviewSchema` 路径，且既有相关测试全部通过。
