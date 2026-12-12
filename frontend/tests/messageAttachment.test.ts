import test from 'node:test';
import assert from 'node:assert/strict';
import type {ChatMessage} from '../src/types/chat';
import {
  adoptAcceptedAttachments,
  countMessageFiles,
  countMessageImages,
  formatAttachmentMeta,
  formatAttachmentSize,
  isImageAttachment,
  splitMessageAttachments,
  toOptimisticMessageAttachment,
  toSessionAttachmentRef,
} from '../src/utils/messageAttachment.ts';

test('formatAttachmentSize 与 formatAttachmentMeta 输出干净文件元信息', () => {
  assert.equal(formatAttachmentSize(512), '512 B');
  assert.equal(formatAttachmentSize(1638), '1.6 KB');
  assert.equal(formatAttachmentSize(2 * 1024 * 1024), '2.00 MB');

  assert.equal(
    formatAttachmentMeta({name: 'back.pdf', extension: 'pdf', sizeBytes: 1638, pageCount: 1}),
    'PDF · 1 页 · 1.6 KB',
  );
  assert.equal(
    formatAttachmentMeta({name: 'spec.docx', extension: 'docx', sizeBytes: 2048, pageCount: null}),
    'DOCX · 2.0 KB',
  );
});

test('toOptimisticMessageAttachment 与 toSessionAttachmentRef 往返保留文件身份', () => {
  const optimistic = toOptimisticMessageAttachment({
    id: '580ed9a0837646eb9f6df4aaa317f8e4',
    name: 'back.pdf',
    size: 1638,
    mime: 'application/pdf',
    kind: 'document',
  });
  assert.equal(optimistic.extension, 'pdf');
  assert.equal(optimistic.pageCount, null);

  const restored = toSessionAttachmentRef(optimistic);
  assert.equal(restored.id, '580ed9a0837646eb9f6df4aaa317f8e4');
  assert.equal(restored.name, 'back.pdf');
  assert.equal(restored.kind, 'document');
  assert.equal(restored.mime, 'application/pdf');
});

test('splitMessageAttachments 与 countMessageImages/Files 按统一口径拆分图片与文件', () => {
  const attachments = [
    {id: 'img1', name: 'shot.png', extension: 'png', kind: 'image' as const, mime: 'image/png', sizeBytes: 1200},
    {id: 'doc1', name: 'spec.pdf', extension: 'pdf', kind: 'document' as const, mime: 'application/pdf', sizeBytes: 3400, pageCount: 2},
  ];
  assert.equal(isImageAttachment(attachments[0]), true);
  assert.equal(isImageAttachment(attachments[1]), false);

  const split = splitMessageAttachments(attachments);
  assert.equal(split.images.length, 1);
  assert.equal(split.files.length, 1);
  assert.equal(countMessageImages({attachments, imageUrls: []}), 1);
  assert.equal(countMessageImages({attachments, imageUrls: ['https://cdn/a.png']}), 2);
  assert.equal(countMessageFiles({attachments}), 1);
});

test('adoptAcceptedAttachments 用受理回执的权威附件换掉已失效的草稿图片地址', () => {
  const message: ChatMessage = {
    id: 'user-1',
    role: 'user',
    content: '继续工作',
    timestamp: 0,
    imageUrls: ['http://127.0.0.1:8089/session/1/draft/images/abc'],
  };
  adoptAcceptedAttachments(message, [
    {id: 'att1', name: 'shot.png', extension: 'png', kind: 'image', mime: 'image/png', sizeBytes: 1200},
  ]);
  assert.deepEqual(message.imageUrls, []);
  assert.equal(message.attachments?.length, 1);
  assert.equal(message.attachments?.[0].id, 'att1');

  // 回执没带附件（幂等回放）时不动：此时没有比现有地址更好的真源，等视图回填。
  const untouched: ChatMessage = {id: 'user-2', role: 'user', content: '', timestamp: 0, imageUrls: ['draft']};
  adoptAcceptedAttachments(untouched, []);
  assert.deepEqual(untouched.imageUrls, ['draft']);
  assert.equal(untouched.attachments, undefined);
});
