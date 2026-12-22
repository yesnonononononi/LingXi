import {draftImageUrl, sessionAttachmentUrl} from '../services/draft';
import {mediaUrl} from '../utils/apiToken';
import type {UserLineReviewItem} from '../utils/userMessageParts';

/**
 * 图片引用：
 * - 提交态传 `draftImageId`（会话草稿图）
 * - 落库/下发/重发态只保留 `attachmentId`（会话持久附件），VO 侧可附带 `url`
 */
export interface ImageReviewImageRef {
  draftImageId?: string | null;
  attachmentId?: string | null;
  name?: string | null;
  url?: string | null;
}

/** 归一化选区坐标 [0, 1]，仅用于前端气泡主图叠加 01/02 标号框。 */
export interface NormalizedRect {
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface ImageReviewItem {
  index?: number;
  cropImage: ImageReviewImageRef;
  rect: NormalizedRect;
  comment: string;
}

export interface ImageReviewSchema {
  type: 'image_review';
  primaryImage: ImageReviewImageRef;
  items: ImageReviewItem[];
}

export interface CodeReviewSchemaItem {
  start: number;
  end: number;
  code: string[];
  comment: string;
}

export interface CodeReviewSchema {
  type: 'code_review';
  fileName?: string | null;
  filePath?: string | null;
  absolutePath?: string | null;
  items: CodeReviewSchemaItem[];
}

/**
 * 技能选择 Schema：只带技能名。
 *
 * <p>技能正文不随消息下发 —— 后端组装模型输入时按当前技能目录解析并注入模型文本，
 * 回放只凭这个技能名显示「当时选了哪个技能」。</p>
 */
export interface SkillSchema {
  type: 'skill';
  name: string;
}

export type ChatInputSchema = CodeReviewSchema | ImageReviewSchema | SkillSchema;

/** 工作台内的草稿评论项（前端编辑态，发送时裁剪图上传后转为 ImageReviewItem）。 */
export interface ImageReviewDraftItem {
  id: string;
  rect: NormalizedRect;
  comment: string;
  cropDataUrl: string;
  cropBlob?: Blob;
}

/** 解析图片引用的可访问地址（兼容 VO url、持久化 attachmentId 与乐观态 draftImageId）。 */
export function resolveSchemaImageUrl(
  ref: ImageReviewImageRef | null | undefined,
  sessionId?: string | number | null,
): string {
  if (!ref) return '';
  if (ref.url) return mediaUrl(ref.url);
  if (sessionId != null && ref.attachmentId) {
    return sessionAttachmentUrl(sessionId, ref.attachmentId);
  }
  if (sessionId != null && ref.draftImageId) {
    return draftImageUrl(String(sessionId), ref.draftImageId);
  }
  return '';
}

/** 将结构化 code_review Schema 转为 UserLineReviewSet 所需的列表结构。 */
export function toUserLineReviewItems(schema: CodeReviewSchema, prefix = 'schema_lr'): UserLineReviewItem[] {
  const path = schema.filePath || schema.absolutePath || '';
  const fallbackName = path.split(/[\\/]/).filter(Boolean).pop() || path;
  const fileName = schema.fileName || fallbackName;
  return (schema.items ?? []).map((item, idx) => ({
    id: `${prefix}_${idx}`,
    fileName,
    filePath: path,
    start: item.start,
    end: item.end,
    code: Array.isArray(item.code) ? item.code : [],
    comment: item.comment ?? '',
  }));
}

export function cloneInputSchemas(schemas?: ChatInputSchema[] | null): ChatInputSchema[] {
  if (!schemas?.length) return [];
  return schemas.map(schema => {
    if (schema.type === 'image_review') {
      return {
        type: 'image_review',
        primaryImage: {...schema.primaryImage},
        items: (schema.items ?? []).map(item => ({
          ...item,
          cropImage: {...item.cropImage},
          rect: {...item.rect},
        })),
      };
    }
    if (schema.type === 'skill') {
      return {type: 'skill', name: schema.name};
    }
    return {
      type: 'code_review',
      fileName: schema.fileName,
      filePath: schema.filePath,
      absolutePath: schema.absolutePath,
      items: (schema.items ?? []).map(item => ({
        ...item,
        code: [...(item.code ?? [])],
      })),
    };
  });
}

/**
 * 序列化为后端域模型严格接收的 JSON 载荷：
 * 剥离下发 VO 侧才有的展示字段（如 `index`、`url`、`fileName`、`filePath`），
 * 避免 Jackson 严格反序列化抛未知属性错误（`inputSchemas 格式不合法`）。
 */
export function serializeInputSchemasForSubmit(schemas: ChatInputSchema[]): string {
  const cleanImageRef = (ref: ImageReviewImageRef) => {
    const out: Record<string, string> = {};
    if (ref.draftImageId) out.draftImageId = ref.draftImageId;
    if (ref.attachmentId) out.attachmentId = ref.attachmentId;
    if (ref.name) out.name = ref.name;
    return out;
  };
  const sanitized = schemas.map(schema => {
    if (schema.type === 'image_review') {
      return {
        type: 'image_review',
        primaryImage: cleanImageRef(schema.primaryImage),
        items: (schema.items ?? []).map(item => ({
          cropImage: cleanImageRef(item.cropImage),
          rect: {
            x: item.rect.x,
            y: item.rect.y,
            w: item.rect.w,
            h: item.rect.h,
          },
          comment: item.comment,
        })),
      };
    }
    if (schema.type === 'skill') {
      return {type: 'skill', name: schema.name};
    }
    return {
      type: 'code_review',
      absolutePath: schema.absolutePath ?? schema.filePath ?? '',
      items: (schema.items ?? []).map(item => ({
        start: item.start,
        end: item.end,
        code: [...(item.code ?? [])],
        comment: item.comment,
      })),
    };
  });
  return JSON.stringify(sanitized);
}
