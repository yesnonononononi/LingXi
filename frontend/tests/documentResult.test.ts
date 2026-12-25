import test from 'node:test';
import assert from 'node:assert/strict';
import {parseDocumentToolResult} from '../src/utils/documentResult.ts';

test('parseDocumentToolResult 解析 PDF 文本模式并剥离尾部模型提示', () => {
  const raw = [
    '《back.pdf》第 1-2 页（共 5 页）',
    '',
    '第一页正文',
    '第二页正文',
    '',
    '[提示: 当前页提取到的有效文本极少，可能是扫描件或图表页；若模型支持视觉，可改用 mode="images" 按页看图]',
    '[提示: 输出已达单次字符上限并截断，请缩小 startPage/endPage 页码范围后继续读取]',
    '[提示: 后续还有第 3-5 页，可继续分页读取]',
  ].join('\n');

  const parsed = parseDocumentToolResult(raw, {attachmentId: '580ed9a0837646eb9f6df4aaa317f8e4', startPage: 1, endPage: 2});

  assert.equal(parsed.title, 'back.pdf');
  assert.equal(parsed.mode, 'text');
  assert.equal(parsed.startPage, 1);
  assert.equal(parsed.endPage, 2);
  assert.equal(parsed.totalPages, 5);
  assert.equal(parsed.body, '第一页正文\n第二页正文');
  assert.equal(parsed.sparse, true);
  assert.equal(parsed.truncated, true);
  assert.equal(parsed.nextStartPage, 3);
  assert.ok(!parsed.body.includes('[提示:'), '模型续读提示不得残留在正文中');
});

test('parseDocumentToolResult 解析 PDF 图片模式与普通文档正文', () => {
  const imgRaw = '已将《scan.pdf》第 3-4 页（共 8 页）渲染为图片，将在下一轮注入上下文。\n[提示: 后续还有第 5-8 页，可继续分页读取]';
  const imgParsed = parseDocumentToolResult(imgRaw);
  assert.equal(imgParsed.mode, 'images');
  assert.equal(imgParsed.title, 'scan.pdf');
  assert.equal(imgParsed.startPage, 3);
  assert.equal(imgParsed.endPage, 4);
  assert.equal(imgParsed.totalPages, 8);
  assert.equal(imgParsed.nextStartPage, 5);

  const docxParsed = parseDocumentToolResult('需求正文内容', JSON.stringify({path: 'docs/方案.docx'}));
  assert.equal(docxParsed.title, '方案.docx');
  assert.equal(docxParsed.mode, 'text');
  assert.equal(docxParsed.body, '需求正文内容');
});

test('parseDocumentToolResult 解析英文 PDF/PPTX/行区间头并剥离 [Note: ...]', () => {
  const pdfRaw = [
    '"report.pdf" pages 1-1 (total 5 pages)',
    '',
    'Page body text',
    '',
    '[Note: Very little usable text was extracted from these pages, which may be scanned or chart-heavy; if the model supports vision, use mode="images" to inspect pages visually]',
    '[Note: Output reached the single-call character limit inside page 1 (showing lines 1-20). Call read_document with path="report.pdf", startPage=1, endPage=1, startLine=21 to continue reading this page]',
    '[Note: Pages 2-5 also remain]',
  ].join('\n');
  const pdfParsed = parseDocumentToolResult(pdfRaw);
  assert.equal(pdfParsed.title, 'report.pdf');
  assert.equal(pdfParsed.mode, 'text');
  assert.equal(pdfParsed.startPage, 1);
  assert.equal(pdfParsed.endPage, 1);
  assert.equal(pdfParsed.totalPages, 5);
  assert.equal(pdfParsed.body, 'Page body text');
  assert.equal(pdfParsed.truncated, true);
  assert.equal(pdfParsed.sparse, true);
  assert.equal(pdfParsed.nextStartPage, 2);

  const imgRaw = 'Rendered "scan.pdf" pages 2-3 (total 6 pages) as images, attached with this result.\n[Note: Pages 4-6 remain and can be read in subsequent calls]';
  const imgParsed = parseDocumentToolResult(imgRaw);
  assert.equal(imgParsed.mode, 'images');
  assert.equal(imgParsed.title, 'scan.pdf');
  assert.equal(imgParsed.startPage, 2);
  assert.equal(imgParsed.endPage, 3);
  assert.equal(imgParsed.totalPages, 6);
  assert.equal(imgParsed.nextStartPage, 4);

  const pptxRaw = [
    '"deck.pptx" slides 2-3 (total 8 slides), lines 1-20',
    '',
    '--- Slide 2 ---',
    'Slide content',
    '',
    '[Note: Slides 2-3 are complete; output reached the single-call character limit. Call read_document with path="deck.pptx", startPage=4 to continue reading remaining slides 4-8]',
  ].join('\n');
  const pptxParsed = parseDocumentToolResult(pptxRaw);
  assert.equal(pptxParsed.title, 'deck.pptx');
  assert.equal(pptxParsed.startPage, 2);
  assert.equal(pptxParsed.endPage, 3);
  assert.equal(pptxParsed.totalPages, 8);
  assert.equal(pptxParsed.truncated, true);
  assert.equal(pptxParsed.nextStartPage, 4);
  assert.equal(pptxParsed.body, '--- Slide 2 ---\nSlide content');

  const xlsxRaw = [
    '"data.xlsx" (sheet "明细") lines 1-50',
    '',
    'colA\tcolB',
    '',
    '[Note: Output reached the single-call character limit at line 50. Call read_document with path="data.xlsx", sheet="明细", startLine=51 to continue]',
    '[Note: Available sheets: 明细, 汇总. Pass sheet="<name>" to read a specific worksheet directly]',
  ].join('\n');
  const xlsxParsed = parseDocumentToolResult(xlsxRaw);
  assert.equal(xlsxParsed.title, 'data.xlsx');
  assert.equal(xlsxParsed.startPage, null);
  assert.equal(xlsxParsed.truncated, true);
  assert.equal(xlsxParsed.body, 'colA\tcolB');
  assert.ok(!xlsxParsed.body.includes('[Note:'));
});
