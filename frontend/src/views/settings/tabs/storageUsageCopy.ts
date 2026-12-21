import {computed} from 'vue';
import {useI18n} from '../../../i18n';

const messages = {
  'zh-CN': {
    title: '占用构成',
    description: '按类别统计数据目录中各类数据的磁盘占用。',
    refresh: '重新统计',
    loading: '正在统计…',
    total: (value: string) => `已统计 ${value}`,
    partial: '扫描超过时限，以上数字只覆盖已扫描的部分',
    loadError: '无法统计磁盘占用，请重试',
    contractError: '占用统计接口返回不完整',
    labels: {
      CHECKPOINTS: '执行检查点',
      FILE_RECORDS: '文件变更基线',
      SESSION_CONTEXT: '上下文正文',
      IMAGES: '图片',
      DRAFTS: '草稿',
      ATTACHMENTS: '会话附件',
      SCHEDULED_ATTACHMENTS: '定时任务附件',
      SPEECH_MODELS: '本地语音模型',
      DATABASE: '数据库',
    } as Record<string, string>,
  },
  'en-US': {
    title: 'Space by type',
    description: 'Disk usage of each kind of data in the data directory.',
    refresh: 'Measure again',
    loading: 'Measuring…',
    total: (value: string) => `${value} measured`,
    partial: 'The scan hit its time limit; the figures cover only what was measured',
    loadError: 'Unable to measure disk usage. Please retry.',
    contractError: 'Incomplete storage usage response',
    labels: {
      CHECKPOINTS: 'Execution checkpoints',
      FILE_RECORDS: 'File change baselines',
      SESSION_CONTEXT: 'Context bodies',
      IMAGES: 'Images',
      DRAFTS: 'Drafts',
      ATTACHMENTS: 'Session attachments',
      SCHEDULED_ATTACHMENTS: 'Scheduled task attachments',
      SPEECH_MODELS: 'Local speech models',
      DATABASE: 'Database',
    } as Record<string, string>,
  },
};

export function useStorageUsageCopy() {
  const { locale } = useI18n();
  return computed(() => messages[locale.value]);
}
