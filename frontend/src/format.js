export function formatNumber(value, digits = 2) {
  if (value === null || value === undefined || value === '') return '—'
  return Number(value || 0).toLocaleString('zh-CN', { maximumFractionDigits: digits })
}

export function formatDateTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value).replace('T', ' ').slice(0, 16)
  return date.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

export function projectStatusLabel(status) {
  return { DRAFT: '待导入', IN_REVIEW: '评估审核中', READY: '待保存方案', COMPLETED: '已完成', ARCHIVED: '已归档' }[status] || status || '—'
}

export function projectStatusClass(status) {
  return { DRAFT: 'neutral', IN_REVIEW: 'warning', READY: 'primary', COMPLETED: 'success', ARCHIVED: 'neutral' }[status] || 'neutral'
}

export function featureStatusLabel(status) {
  return {
    PENDING_IDENTIFICATION: '待识别', IDENTIFIED: '已识别', PENDING_CONFIRMATION: '待人工确认',
    CONFIRMED: '已确认', EXCLUDED: '不计入', INSUFFICIENT_INFORMATION: '信息不足',
  }[status] || status || '待识别'
}

export function featureStatusClass(status) {
  return {
    PENDING_IDENTIFICATION: 'neutral', IDENTIFIED: 'primary', PENDING_CONFIRMATION: 'warning',
    CONFIRMED: 'success', EXCLUDED: 'neutral', INSUFFICIENT_INFORMATION: 'danger',
  }[status] || 'neutral'
}

export function categoryLabel(category) {
  return { ILF: '内部逻辑文件', EIF: '外部接口文件', EI: '外部输入', EO: '外部输出', EQ: '外部查询' }[category] || category || '未定'
}

export function levelLabel(level) {
  return { LOW: '低', MEDIUM: '中', HIGH: '高' }[level] || level || '—'
}

export function modificationLabel(value) {
  return { NEW: '新增', MODIFIED: '修改', DELETED: '删除' }[value] || value || '—'
}
