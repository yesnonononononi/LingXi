import {resolveSchemaImageUrl, type ImageReviewSchema, type NormalizedRect} from '../types/chatInputSchema';

/**
 * 图片格上的一条标注评论：主图选区 + 评论正文 + 局部裁剪图。
 *
 * <p>`rect` 是相对主图的归一化坐标，格子据此画选区框；`cropUrl` 为空表示裁剪图缺失，
 * 评论列表里不出缩略图按钮。</p>
 */
export interface UserMediaComment {
  index: number;
  comment: string;
  cropUrl: string;
  rect: NormalizedRect;
}

/**
 * 用户气泡里的一格图片：普通上传图与带标注的图片评论共用同一种数据形状。
 *
 * <p>`comments` 为空即普通图片，格子不挂评论角标。</p>
 */
export interface UserMediaItem {
  /** 同一条消息内唯一：普通图与图片评论集各自从 0 起编号，靠前缀区分。 */
  key: string;
  src: string;
  /** 文件名（悬浮提示与预览标题用）；空串表示服务端没给名字。 */
  name: string;
  comments: UserMediaComment[];
}

/**
 * 把气泡里的两路图片（普通图片地址、`image_review` 图片评论集）摊平成同一排格子数据。
 *
 * @param input 见字段注释；`sessionId` 用于把持久化附件标识解析成可访问地址。
 */
export function toUserMediaItems(input: {
  images: ReadonlyArray<{src: string; name: string}>;
  reviews: ReadonlyArray<ImageReviewSchema>;
  sessionId?: string | number | null;
}): UserMediaItem[] {
  const items: UserMediaItem[] = input.images.map((image, index) => ({
    key: `image-${index}`,
    src: image.src,
    name: image.name,
    comments: [],
  }));
  input.reviews.forEach((review, reviewIndex) => {
    const src = resolveSchemaImageUrl(review.primaryImage, input.sessionId);
    // 主图解析不出地址（历史数据缺标识）：这一格画不出来，跳过而不是留个空框。
    if (!src) return;
    items.push({
      key: `review-${reviewIndex}`,
      src,
      name: review.primaryImage?.name ?? '',
      comments: (review.items ?? []).map((item, index) => ({
        index: item.index ?? index + 1,
        comment: item.comment,
        cropUrl: resolveSchemaImageUrl(item.cropImage, input.sessionId),
        rect: item.rect,
      })),
    });
  });
  return items;
}
