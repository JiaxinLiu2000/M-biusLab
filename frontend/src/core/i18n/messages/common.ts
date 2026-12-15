// Shared vocabulary reused by several features: actions, state words, status words, time units, pagination.
export const common = {
  en: {
    'common.close': 'Close',
    'common.loading': 'Loading',
    'common.empty': 'Nothing here yet.',
    'common.trend': 'trend',
    'common.holdToConfirm': '{label} (press and hold)',
    'common.dot.running': 'Running',
    'common.dot.idle': 'Idle',
    'common.dot.failed': 'Failed',
    'common.dot.halted': 'Halted',
    'common.dot.ok': 'OK',
    'common.dot.warn': 'Warning',
  },
  zh: {
    'common.close': '关闭',
    'common.loading': '加载中',
    'common.empty': '这里还没有内容。',
    'common.trend': '趋势',
    'common.holdToConfirm': '{label}（长按确认）',
    'common.dot.running': '运行中',
    'common.dot.idle': '空闲',
    'common.dot.failed': '失败',
    'common.dot.halted': '已停机',
    'common.dot.ok': '正常',
    'common.dot.warn': '警告',
  },
} as { en: Record<string, string>; zh: Record<string, string> };
