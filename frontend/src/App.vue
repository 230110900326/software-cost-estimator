<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import {
  ArrowLeft, ArrowRight, Calculator, Check, CheckCircle2, CircleAlert, Download,
  FileCheck2, FileSpreadsheet, Filter, Layers, LoaderCircle, RotateCcw, Search,
  ShieldCheck, Trash2, Upload,
} from 'lucide-vue-next'

const apiBaseUrl = String(import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '')
const localHost = ['localhost', '127.0.0.1'].includes(window.location.hostname)
const hostedWithTunnel = window.location.hostname === 'wangdada.site'
const staticPreview = !apiBaseUrl && !localHost && !hostedWithTunnel
function apiPath(path) {
  return `${apiBaseUrl}${path}`
}

const uploadId = ref('')
const sourceName = ref('')
const preview = ref(null)
const selectedSheetName = ref('')
const selectedTemplate = ref('standard')
const headerRow = ref(1)
const mapping = ref({})
const features = ref([])
const currentStep = ref(0)
const projectName = ref('')
const reportFileName = ref('')
const options = ref({ stageFactors: [], applicationFactors: [], languageFactors: [] })
const stageFactor = ref(1.21)
const applicationFactor = ref(1)
const languageFactor = ref(1)
const productivity = ref(6.19)
const result = ref(null)
const busy = ref(false)
const error = ref('')
const fileInput = ref(null)
const dragging = ref(false)
const selection = ref(new Set())
const reviewFilter = ref('all')
const searchQuery = ref('')
const bulkField = ref('subsystemName')
const bulkValue = ref('')

const steps = [
  ['上传资料', '读取 Excel 或 Word 功能清单'],
  ['识别字段', '确认表头与列映射'],
  ['核对与估算', '补全信息并检查层级'],
  ['生成报告', '导出造价评估文件'],
]
const mappingFields = [
  ['system_name', '系统'], ['subsystem_name', '子系统'], ['module_level_1', '一级功能模块'],
  ['module_level_2', '二级功能模块'], ['module_level_3', '三级功能模块'], ['module_level_4', '四级功能模块'],
  ['original_description', '功能描述'],
  ['counting_item_name', '计数项名称'], ['function_category', '功能类别'],
  ['complexity_level', '复杂度'], ['reuse_level', '复用度'], ['remark', '备注'],
  ['modification_type', '修改类型'],
]
const hierarchyFields = ['systemName', 'subsystemName', 'moduleLevel1', 'moduleLevel2', 'moduleLevel3', 'moduleLevel4']
const hierarchyNames = {
  systemName: '系统', subsystemName: '子系统', moduleLevel1: '一级功能模块', moduleLevel2: '二级功能模块',
  moduleLevel3: '三级功能模块', moduleLevel4: '四级功能模块',
}
const fieldNames = {
  countingItemName: '计数项名称', systemName: '系统', subsystemName: '子系统', moduleLevel1: '一级功能模块', moduleLevel2: '二级功能模块',
  moduleLevel3: '三级功能模块', moduleLevel4: '四级功能模块',
  modificationType: '修改类型',
}
const bulkChoices = {
  systemName: ['输入系统名称', 'text'],
  subsystemName: ['输入子系统名称', 'text'], moduleLevel1: ['输入一级功能模块', 'text'], moduleLevel2: ['输入二级功能模块', 'text'],
  moduleLevel3: ['输入三级功能模块', 'text'], moduleLevel4: ['输入四级功能模块', 'text'],
  countingItemName: ['输入计数项名称', 'text'],
  modificationType: ['选择修改类型', [['NEW', '新增'], ['MODIFIED', '修改'], ['DELETED', '删除']]],
}
const filterOptions = [
  ['all', '全部'], ['issue', '待补项'], ['hierarchy', '缺层级'], ['included', '已计入'], ['excluded', '未计入'],
]

const sheet = computed(() => preview.value?.sheets?.find((item) => item.sheetName === selectedSheetName.value) ?? null)
const mappedCount = computed(() => Object.values(mapping.value).filter((column) => column !== '' && column !== null && column !== undefined).length)
const autoMappedCount = computed(() => Object.keys(sheet.value?.suggestedMapping || {}).filter((field) => mapping.value[field] !== null && mapping.value[field] !== undefined && mapping.value[field] !== '').length)

watch(selectedSheetName, () => {
  if (!sheet.value) return
  selectedTemplate.value = sheet.value.templateId || 'standard'
  headerRow.value = sheet.value.detectedHeaderRow || 1
  mapping.value = { ...sheet.value.suggestedMapping }
})
watch(bulkField, () => { bulkValue.value = '' })

function missingFields(feature) {
  return ['subsystemName', 'moduleLevel1', 'moduleLevel2', 'countingItemName']
    .filter((field) => !String(feature[field] || '').trim())
}
function matchesFilter(feature) {
  const missing = missingFields(feature)
  if (reviewFilter.value === 'issue') return feature.included && missing.length > 0
  if (reviewFilter.value === 'hierarchy') return missing.some((field) => hierarchyNames[field])
  if (reviewFilter.value === 'included') return feature.included
  if (reviewFilter.value === 'excluded') return !feature.included
  return true
}
function matchesSearch(feature) {
  const query = searchQuery.value.trim().toLowerCase()
  return !query || [feature.sourceRow, feature.subsystemName, feature.moduleLevel1, feature.moduleLevel2,
    feature.moduleLevel3, feature.moduleLevel4, feature.modificationType,
    feature.countingItemName, feature.originalDescription, feature.remark].some((value) => String(value || '').toLowerCase().includes(query))
}

const reviewFeatures = computed(() => features.value.filter((feature) => matchesFilter(feature) && matchesSearch(feature)))
const includedFeatures = computed(() => features.value.filter((feature) => feature.included))
const includedCount = computed(() => includedFeatures.value.length)
const issueCount = computed(() => includedFeatures.value.filter((feature) => missingFields(feature).length).length)
const completeCount = computed(() => includedCount.value - issueCount.value)
const autoExcludedCount = computed(() => features.value.filter((feature) => feature.autoExcluded).length)
const completionRate = computed(() => includedCount.value ? Math.round((completeCount.value / includedCount.value) * 100) : 0)
const reportTypeCounts = computed(() => {
  const counts = { ILF: 0, EIF: 0, EI: 0, EO: 0, EQ: 0 }
  for (const item of result.value?.itemResults || []) counts[item.functionType] = (counts[item.functionType] || 0) + 1
  return counts
})
const outputFileName = computed(() => {
  const custom = reportFileName.value.trim()
  const base = custom || `${projectName.value || '软件造价评估'}-造价评估`
  const safe = base.replace(/[\\/:*?"<>|]/g, '').replace(/\.xlsx$/i, '').trim()
  return `${safe || '软件造价评估'}.xlsx`
})
const selectedCount = computed(() => selection.value.size)
const allVisibleSelected = computed(() => reviewFeatures.value.length > 0 && reviewFeatures.value.every((feature) => selection.value.has(feature.id)))
const bulkControl = computed(() => bulkChoices[bulkField.value])
const filterCounts = computed(() => Object.fromEntries(filterOptions.map(([key]) => [key, features.value.filter((feature) => {
  const missing = missingFields(feature)
  if (key === 'issue') return feature.included && missing.length
  if (key === 'hierarchy') return missing.some((field) => hierarchyNames[field])
  if (key === 'included') return feature.included
  if (key === 'excluded') return !feature.included
  return true
}).length])))

onMounted(async () => {
  if (staticPreview) return
  try {
    const response = await fetch(apiPath('/api/v1/options'))
    if (!response.ok) throw new Error('参数读取失败')
    options.value = await response.json()
    productivity.value = options.value.productivityMedianHoursPerFp || 6.19
    if (options.value.stageFactors?.length) stageFactor.value = Number(options.value.stageFactors.find((item) => Number(item.factor) === 1.21)?.factor ?? options.value.stageFactors[0].factor)
    if (options.value.applicationFactors?.length) applicationFactor.value = Number(options.value.applicationFactors.find((item) => Number(item.factor) === 1)?.factor ?? options.value.applicationFactors[0].factor)
    if (options.value.languageFactors?.length) languageFactor.value = Number(options.value.languageFactors.find((item) => Number(item.factor) === 1)?.factor ?? options.value.languageFactors[0].factor)
  } catch (exception) { error.value = exception.message }
})

async function readError(response) {
  try {
    const body = await response.json()
    return body.message || body.detail?.message || body.detail || '请求失败，请重试'
  } catch { return '请求失败，请重试' }
}
function handleDrop(event) {
  dragging.value = false
  uploadFile(event.dataTransfer?.files?.[0])
}
async function uploadChunked(file) {
  const token = crypto.randomUUID().replaceAll('-', '')
  const chunkSize = 512 * 1024
  const totalChunks = Math.ceil(file.size / chunkSize)
  let next = 0
  async function worker() {
    while (next < totalChunks) {
      const index = next++
      const chunk = file.slice(index * chunkSize, Math.min((index + 1) * chunkSize, file.size))
      const bytes = new Uint8Array(await chunk.arrayBuffer())
      let binary = ''
      for (let offset = 0; offset < bytes.length; offset += 0x8000) {
        binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000))
      }
      const response = await fetch(apiPath(`/api/v1/imports/upload/chunks/${token}/${index}`), {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ contentBase64: btoa(binary) }),
      })
      if (!response.ok) throw new Error(await readError(response))
    }
  }
  await Promise.all(Array.from({ length: Math.min(6, totalChunks) }, () => worker()))
  const response = await fetch(apiPath(`/api/v1/imports/upload/chunks/${token}/complete`), {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ originalName: file.name, totalChunks }),
  })
  if (!response.ok) throw new Error(await readError(response))
  return response.json()
}
async function uploadFile(file) {
  if (!file || staticPreview) return
  error.value = ''
  busy.value = true
  try {
    let data
    if (file.size > 2 * 1024 * 1024) {
      data = await uploadChunked(file)
    } else {
      const form = new FormData()
      form.append('file', file)
      const response = await fetch(apiPath('/api/v1/imports/upload'), { method: 'POST', body: form })
      if (!response.ok) throw new Error(await readError(response))
      data = await response.json()
    }
    uploadId.value = data.uploadId
    sourceName.value = data.sourceName
    preview.value = data
    selectedSheetName.value = data.sheets?.find((item) => Object.keys(item.suggestedMapping || {}).length > 1)?.sheetName || data.sheets?.[0]?.sheetName || ''
    features.value = []
    selection.value = new Set()
    currentStep.value = 1
  } catch (exception) { error.value = exception.message }
  finally { busy.value = false; if (fileInput.value) fileInput.value.value = '' }
}
function normalizeCategory(value) {
  const normalized = String(value || '').trim().toUpperCase()
  const aliases = { '内部逻辑文件': 'ILF', '外部接口文件': 'EIF', '外部输入': 'EI', '外部输出': 'EO', '外部查询': 'EQ' }
  return ['ILF', 'EIF', 'EI', 'EO', 'EQ'].includes(normalized) ? normalized : (aliases[value] || '')
}
function normalizeLevel(value) {
  const normalized = String(value || '').trim().toUpperCase()
  if (['LOW', '低'].includes(normalized)) return 'LOW'
  if (['MEDIUM', '中'].includes(normalized)) return 'MEDIUM'
  if (['HIGH', '高'].includes(normalized)) return 'HIGH'
  return ''
}
function normalizeModification(value) {
  const normalized = String(value || '').trim().toUpperCase()
  if (['NEW', '新增', '新建'].includes(normalized)) return 'NEW'
  if (['MODIFIED', 'MODIFY', '修改', '改造'].includes(normalized)) return 'MODIFIED'
  if (['DELETED', 'DELETE', '删除', '下线'].includes(normalized)) return 'DELETED'
  return 'NEW'
}
function inheritHierarchy(rows) {
  const carried = {}
  for (const row of rows) {
    let compatible = true
    for (let level = 0; level < hierarchyFields.length; level++) {
      const field = hierarchyFields[level]
      const explicit = String(row[field] || '').trim()
      if (explicit) {
        if (carried[field] && carried[field] !== explicit) {
          for (let deeper = level + 1; deeper < hierarchyFields.length; deeper++) delete carried[hierarchyFields[deeper]]
        }
        carried[field] = explicit
        compatible = true
      } else if (compatible && carried[field]) row[field] = carried[field]
      else compatible = false
    }
  }
  return rows
}
async function extractRows() {
  if (!sheet.value) return
  error.value = ''
  busy.value = true
  const mappedColumns = Object.fromEntries(Object.entries(mapping.value)
    .filter(([, column]) => column !== '' && column !== null && column !== undefined)
    .map(([field, column]) => [field, Number(column)]))
  try {
    const response = await fetch(apiPath(`/api/v1/imports/${uploadId.value}/extract`), {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ sheetName: selectedSheetName.value, headerRow: Number(headerRow.value), mapping: mappedColumns }),
    })
    if (!response.ok) throw new Error(await readError(response))
    const data = await response.json()
    features.value = inheritHierarchy(data.rows.map((row, index) => {
      const analysis = row.analysis || {}
      const autoExcluded = Boolean(analysis.excluded)
      return {
        id: `row-${row.source_row}-${index}`, sourceRow: row.source_row,
        systemName: row.system_name || '', subsystemName: row.subsystem_name || '',
        moduleLevel1: row.module_level_1 || '', moduleLevel2: row.module_level_2 || '',
        moduleLevel3: row.module_level_3 || '', moduleLevel4: row.module_level_4 || '',
        originalDescription: row.original_description || '', countingItemName: row.counting_item_name || '',
        functionCategory: normalizeCategory(row.function_category), complexityLevel: normalizeLevel(row.complexity_level),
        reuseLevel: normalizeLevel(row.reuse_level), modificationType: normalizeModification(row.modification_type),
        remark: row.remark || '', analysis,
        autoExcluded, exclusionReason: analysis.exclusion_reason || '', quantity: 1, included: !autoExcluded,
      }
    }))
    selection.value = new Set()
    reviewFilter.value = 'all'
    currentStep.value = 2
  } catch (exception) { error.value = exception.message }
  finally { busy.value = false }
}

function makePayload() {
  return {
    template: selectedTemplate.value, projectName: projectName.value,
    features: features.value.map((feature) => ({
      id: feature.id, systemName: feature.systemName, subsystemName: feature.subsystemName,
      moduleLevel1: feature.moduleLevel1, moduleLevel2: feature.moduleLevel2,
      moduleLevel3: feature.moduleLevel3, moduleLevel4: feature.moduleLevel4,
      originalDescription: feature.originalDescription, countingItemName: feature.countingItemName,
      functionCategory: feature.functionCategory, complexityLevel: feature.complexityLevel,
      reuseLevel: feature.reuseLevel, remark: feature.remark, quantity: feature.quantity, included: feature.included,
      modificationType: feature.modificationType,
    })),
    parameters: {
      stageFactor: stageFactor.value, applicationFactor: applicationFactor.value, languageFactor: languageFactor.value,
      productivityMedianHoursPerFp: productivity.value, hoursPerPersonMonth: options.value.hoursPerPersonMonth || 165.36,
      costPerPersonMonthWan: options.value.costPerPersonMonthWan || 1.2, lowProductivityMultiplier: 0.8, highProductivityMultiplier: 1.2,
    },
  }
}
async function calculateAndExport() {
  if (issueCount.value || !includedCount.value) return
  error.value = ''
  busy.value = true
  result.value = null
  const payload = makePayload()
  try {
    const calculated = await fetch(apiPath('/api/v1/estimates/calculate'), { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload) })
    if (!calculated.ok) throw new Error(await readError(calculated))
    result.value = await calculated.json()
    const response = await fetch(apiPath(`/api/v1/imports/${uploadId.value}/export`), { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload) })
    if (!response.ok) throw new Error(await readError(response))
    const blob = await response.blob()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = outputFileName.value
    link.click()
    URL.revokeObjectURL(url)
    currentStep.value = 3
  } catch (exception) { error.value = exception.message }
  finally { busy.value = false }
}
function toggleSelected(id) {
  const next = new Set(selection.value)
  next.has(id) ? next.delete(id) : next.add(id)
  selection.value = next
}
function toggleVisibleSelection() {
  const next = new Set(selection.value)
  const shouldSelect = !allVisibleSelected.value
  for (const feature of reviewFeatures.value) shouldSelect ? next.add(feature.id) : next.delete(feature.id)
  selection.value = next
}
function selectAllIssues() {
  selection.value = new Set(features.value.filter((feature) => feature.included && missingFields(feature).length).map((feature) => feature.id))
  reviewFilter.value = 'issue'
}
function applyBulkValue() {
  if (!selection.value.size || !String(bulkValue.value || '').trim()) return
  const value = String(bulkValue.value).trim()
  features.value = features.value.map((feature) => selection.value.has(feature.id) ? { ...feature, [bulkField.value]: value } : feature)
  bulkValue.value = ''
}
async function resetWorkflow() {
  if (uploadId.value) await fetch(apiPath(`/api/v1/imports/${uploadId.value}`), { method: 'DELETE' }).catch(() => {})
  uploadId.value = ''; sourceName.value = ''; preview.value = null; features.value = []; result.value = null; error.value = ''
  reportFileName.value = ''; projectName.value = ''
  selection.value = new Set(); currentStep.value = 0
}
function formatNumber(value, digits = 2) {
  return Number(value || 0).toLocaleString('zh-CN', { maximumFractionDigits: digits })
}
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <div class="brand"><span class="brand-mark"><Calculator :size="19" /></span><div><strong>造价评估</strong><small>IFPUG WORKSPACE</small></div></div>
      <div class="sidebar-section-label">评估流程</div>
      <nav class="workflow-nav" aria-label="评估流程">
        <button v-for="(item, index) in steps" :key="item[0]" class="workflow-item" :class="{ active: currentStep === index, complete: currentStep > index }" :disabled="index > currentStep" @click="index < currentStep && (currentStep = index)">
          <span class="workflow-index"><Check v-if="currentStep > index" :size="13" /><template v-else>{{ index + 1 }}</template></span>
          <span><strong>{{ item[0] }}</strong><small>{{ item[1] }}</small></span>
        </button>
      </nav>
      <div class="sidebar-spacer"></div>
      <div class="sidebar-trust"><ShieldCheck :size="17" /><div><strong>本地处理</strong><span>文件仅保留在当前设备</span></div></div>
    </aside>

    <main class="main-area">
      <header class="topbar"><div class="breadcrumb"><span>工作台</span><b>/</b><strong>{{ steps[Math.min(currentStep, 3)][0] }}</strong></div><div class="topbar-meta"><span class="status-dot" :class="{ preview: staticPreview }"></span>{{ staticPreview ? '静态界面预览' : '服务已连接' }}<span></span>IFPUG 功能点法</div></header>
      <div class="workspace">
        <div class="page-heading"><div><h1>{{ currentStep === 0 ? '新建造价评估' : currentStep === 1 ? '确认字段映射' : currentStep === 2 ? '核对功能项' : '评估报告' }}</h1><p>{{ currentStep === 0 ? '上传功能清单，完成字段识别、核对与报告导出。' : sourceName }}</p></div><button v-if="currentStep > 0" class="icon-button" title="重新开始" aria-label="重新开始" @click="resetWorkflow"><RotateCcw :size="17" /></button></div>
        <div v-if="error" class="alert" role="alert"><CircleAlert :size="18" /><span>{{ error }}</span></div>
        <div v-if="staticPreview" class="preview-state"><CircleAlert :size="17" /><div><strong>当前是静态界面预览</strong><span>页面未连接 Spring Boot 后端，不能上传或生成报告。部署后端并配置 VITE_API_BASE_URL 后即可启用完整功能。</span></div></div>

        <section v-if="currentStep === 0" class="upload-view">
          <div class="page-intro"><div><h2>从功能清单开始</h2><p>你只需输入要建设的业务功能。类别、复杂度、复用度等结果由系统在最终报告中生成；缺失时复杂度与复用度默认“低”，类别默认 EI。</p></div><div class="intro-badges"><span><Layers :size="15" />层级自动继承</span><span><FileCheck2 :size="15" />字段自动映射</span><span><ShieldCheck :size="15" />完整报告自动生成</span></div></div>
          <div class="upload-card panel">
            <input ref="fileInput" class="visually-hidden" type="file" accept=".xlsx,.xlsm,.docx" :disabled="staticPreview" @change="uploadFile($event.target.files[0])" />
            <button class="dropzone" :class="{ dragging }" :disabled="busy || staticPreview" @click="fileInput?.click()" @dragenter.prevent="dragging = true" @dragover.prevent="dragging = true" @dragleave.prevent="dragging = false" @drop.prevent="handleDrop">
              <span class="upload-icon"><LoaderCircle v-if="busy" class="spin" :size="23" /><Upload v-else :size="23" /></span>
              <div><strong>{{ staticPreview ? '静态预览：尚未连接后端' : busy ? '正在分析资料…' : dragging ? '松开鼠标，开始导入' : '点击选择 Excel 或 Word 技术方案，也可拖拽到此处' }}</strong><span>{{ staticPreview ? '部署后端并配置接口地址后即可上传处理' : '支持 .xlsx、.xlsm 和 .docx，单个文件不超过 20 MB' }}</span></div>
              <span class="button secondary">{{ staticPreview ? '暂不可用' : '选择文件' }}</span>
            </button>
            <div class="upload-steps"><div><span>01</span><strong>自动读取</strong><small>定位有效工作表与表头行</small></div><div><span>02</span><strong>整理功能清单</strong><small>继承系统、子系统和功能模块</small></div><div><span>03</span><strong>生成评估报告</strong><small>写入 IFPUG 指标并扩展模板内容</small></div></div>
          </div>
        </section>

        <section v-else-if="currentStep === 1" class="panel mapping-panel">
          <div class="panel-title"><div><h2>字段映射</h2><p>已根据表头自动匹配，可修改任意字段对应的列。</p></div><div class="recognition-badge"><CheckCircle2 :size="15" />已自动识别 {{ autoMappedCount }} 个字段</div></div>
          <div class="mapping-controls"><label class="field"><span>工作表</span><select v-model="selectedSheetName"><option v-for="item in preview?.sheets" :key="item.sheetName" :value="item.sheetName">{{ item.sheetName }} · {{ item.maxRow }} 行</option></select></label><label class="field short-field"><span>表头行</span><input v-model.number="headerRow" type="number" min="1" max="1000" /></label><div class="mapping-progress"><strong>{{ mappedCount }}<small>/ 13</small></strong><span>已映射字段</span></div></div>
          <div class="mapping-list"><label v-for="([field, label], index) in mappingFields" :key="field" class="mapping-row" :class="{ recognized: mapping[field] }"><span class="mapping-field"><small>{{ String(index + 1).padStart(2, '0') }}</small>{{ label }}</span><select v-model.number="mapping[field]"><option :value="null">不映射此字段</option><option v-for="(header, columnIndex) in sheet?.headers || []" :key="columnIndex" :value="columnIndex + 1">{{ String.fromCharCode(65 + columnIndex) }} · {{ header || `第 ${columnIndex + 1} 列` }}</option></select><span v-if="mapping[field]" class="mapped-check"><Check :size="12" />已匹配</span><span v-else class="mapped-empty">未映射</span></label></div>
          <div v-if="sheet?.sampleRows?.length" class="sample-strip"><span class="sample-label">数据预览</span><span v-for="(cell, index) in sheet.sampleRows[0].slice(0, 8)" :key="index" class="sample-cell">{{ cell || '—' }}</span></div>
          <div class="panel-actions"><button class="button secondary" @click="currentStep = 0"><ArrowLeft :size="16" />重新上传</button><button class="button primary" :disabled="busy || !sheet || !mappedCount" @click="extractRows"><LoaderCircle v-if="busy" class="spin" :size="16" />{{ busy ? '正在读取…' : '读取并自动补全' }}<ArrowRight v-if="!busy" :size="16" /></button></div>
        </section>

        <section v-else-if="currentStep === 2" class="review-view">
          <div class="summary-cards"><div class="summary-card"><span>功能项</span><strong>{{ features.length }}</strong><small>从工作簿读取</small></div><div><span>已完整</span><strong>{{ completeCount }}</strong><small>完成度 {{ completionRate }}%</small></div><div :class="{ warning: issueCount }"><span>待补全</span><strong>{{ issueCount }}</strong><small>{{ issueCount ? '缺少层级或计数项名称' : '全部字段完整' }}</small></div><div><span>计入估算</span><strong>{{ includedCount }}</strong><small>系统自动排除 {{ autoExcludedCount }} 项</small></div></div>

          <div class="table-card panel">
            <div class="table-toolbar"><div><h2>功能项清单</h2><span>展示 {{ reviewFeatures.length }} / {{ features.length }} 条</span></div><div class="search-box"><Search :size="15" /><input v-model="searchQuery" placeholder="搜索子系统、模块、计数项或行号" /></div><label class="button secondary add-file"><Upload :size="15" />更换文件<input type="file" accept=".xlsx,.xlsm,.docx" @change="uploadFile($event.target.files[0])" /></label></div>
            <div class="filter-bar"><div class="filter-tabs"><button v-for="[key, label] in filterOptions" :key="key" :class="{ active: reviewFilter === key }" @click="reviewFilter = key">{{ label }}<span>{{ filterCounts[key] }}</span></button></div><button v-if="issueCount" class="text-action" @click="selectAllIssues">选中全部待补项</button></div>

            <div v-if="selectedCount" class="batch-bar"><div><Filter :size="15" /><strong>已选择 {{ selectedCount }} 项</strong></div><select v-model="bulkField"><option v-for="[field, label] in fieldNames" :key="field" :value="field">{{ label }}</option></select><select v-if="bulkControl[1] !== 'text'" v-model="bulkValue"><option value="">{{ bulkControl[0] }}</option><option v-for="[value, text] in bulkControl[1]" :key="value" :value="value">{{ text }}</option></select><input v-else v-model="bulkValue" :placeholder="bulkControl[0]" /><button class="button primary small" :disabled="!bulkValue" @click="applyBulkValue">批量填写</button><button class="icon-button small" title="取消选择" @click="selection = new Set()"><span>取消</span></button></div>
            <div v-else-if="issueCount" class="inline-warning"><CircleAlert :size="15" /><span>{{ issueCount }} 条纳入项缺少层级字段或计数项名称。</span></div>

            <div class="table-wrap"><table><thead><tr><th class="select-col"><input type="checkbox" :checked="allVisibleSelected" aria-label="选择当前全部行" @change="toggleVisibleSelection" /></th><th class="number-col">行号</th><th class="include-col">计入</th><th>系统</th><th>子系统</th><th>一级模块</th><th>二级模块</th><th>三级模块</th><th>四级模块</th><th>计数项名称</th><th class="description-col">功能描述</th><th>修改类型</th><th class="remark-col">备注</th></tr></thead><tbody>
              <tr v-for="feature in reviewFeatures" :key="feature.id" :class="{ excluded: !feature.included, selected: selection.has(feature.id), 'has-issue': feature.included && missingFields(feature).length }"><td><input type="checkbox" :checked="selection.has(feature.id)" :aria-label="`选择第 ${feature.sourceRow} 行`" @change="toggleSelected(feature.id)" /></td><td><span class="row-number">{{ feature.sourceRow }}</span><small v-if="feature.autoExcluded" class="exclude-tag" :title="feature.exclusionReason">排除</small></td><td><input v-model="feature.included" type="checkbox" :disabled="feature.autoExcluded" :title="feature.autoExcluded ? feature.exclusionReason : ''" :aria-label="`计入第 ${feature.sourceRow} 行`" /></td><td><input v-model.trim="feature.systemName" class="cell-input" :class="{ missing: feature.included && !feature.systemName }" placeholder="填写系统" /></td><td><input v-model.trim="feature.subsystemName" class="cell-input" :class="{ missing: feature.included && !feature.subsystemName }" placeholder="填写子系统" /></td><td><input v-model.trim="feature.moduleLevel1" class="cell-input" :class="{ missing: feature.included && !feature.moduleLevel1 }" placeholder="一级模块" /></td><td><input v-model.trim="feature.moduleLevel2" class="cell-input" :class="{ missing: feature.included && !feature.moduleLevel2 }" placeholder="二级模块" /></td><td><input v-model.trim="feature.moduleLevel3" class="cell-input" placeholder="三级模块（可空）" /></td><td><input v-model.trim="feature.moduleLevel4" class="cell-input" placeholder="四级模块（可空）" /></td><td><input v-model.trim="feature.countingItemName" class="cell-input" :class="{ missing: feature.included && !feature.countingItemName }" placeholder="填写计数项" /></td><td><textarea v-model="feature.originalDescription" class="cell-input description-input" rows="2" /></td><td><select v-model="feature.modificationType" class="cell-select"><option value="NEW">新增</option><option value="MODIFIED">修改</option><option value="DELETED">删除</option></select></td><td><input v-model="feature.remark" class="cell-input" :title="feature.exclusionReason || ''" placeholder="—" /></td></tr>
              <tr v-if="!reviewFeatures.length"><td colspan="13" class="empty-state">当前条件下没有功能项，请调整筛选或搜索内容。</td></tr>
            </tbody></table></div><div class="table-footer">此表只展示输入的业务功能清单。类别、UFP、复杂度、复用度、US 与金额将在生成报告时由系统写入 Excel 模板。</div>
          </div>

          <section class="estimate-settings panel">
            <div class="settings-heading"><div><h2>报告设置</h2><p>配置项目名称和文件名称，并确认本次导出的内容</p></div><span>{{ selectedTemplate === 'modification' ? '重用程度 + 修改类型模板' : '复杂程度 + 复用程度模板' }}</span></div>
            <div class="settings-grid report-settings-grid">
              <label class="field"><span>项目名称</span><input v-model.trim="projectName" placeholder="填写项目全称" /></label>
              <label class="field"><span>报告文件名</span><div class="filename-input"><input v-model.trim="reportFileName" :placeholder="projectName ? `${projectName}-造价评估` : '软件造价评估'" /><small>.xlsx</small></div></label>
              <div class="setting-card"><span>输出模板</span><strong>{{ selectedTemplate === 'modification' ? '重用程度 + 修改类型' : '复杂程度 + 复用程度' }}</strong><small>沿用模板原公式与单价</small></div>
              <div class="setting-card"><span>导出格式</span><strong>Excel 工作簿</strong><small>.xlsx · 保留样式和合并单元格</small></div>
              <div class="setting-card"><span>功能项处理</span><strong>{{ includedCount }} 项计入 · {{ autoExcludedCount }} 项排除</strong><small>未计入项备注统一为“不计入功能点”</small></div>
            </div>
          </section>
          <div class="panel-actions review-footer"><button class="button secondary" @click="currentStep = 1"><ArrowLeft :size="16" />返回字段映射</button><div class="footer-primary"><span v-if="issueCount">请先补齐 {{ issueCount }} 条功能项</span><button class="button primary" :disabled="busy || issueCount > 0 || includedCount === 0" @click="calculateAndExport"><LoaderCircle v-if="busy" class="spin" :size="16" /><Calculator v-else :size="16" />{{ busy ? '正在计算并生成…' : '计算并下载评估文件' }}<ArrowRight v-if="!busy" :size="16" /></button></div></div>
        </section>

        <section v-else class="result-view panel"><div class="success-mark"><Check :size="25" /></div><h2>评估文件已生成</h2><p class="result-name">{{ outputFileName }}</p><div v-if="result" class="summary-grid"><div><span>未调整功能点 UFP</span><strong>{{ formatNumber(result.ufpTotal) }}</strong></div><div><span>规模 US</span><strong>{{ formatNumber(result.usTotal) }}</strong></div><template v-if="selectedTemplate === 'standard'"><div><span>调整后规模</span><strong>{{ formatNumber(result.adjustedSize, 4) }}</strong></div><div><span>中位费用（万元）</span><strong>{{ formatNumber(result.costWan?.median, 4) }}</strong></div></template><template v-else><div><span>计价方式</span><strong>报告模板公式</strong></div><div><span>单价来源</span><strong>开发费用估算</strong></div></template></div><div v-if="result" class="report-derived"><div><strong>报告已写入模板规定的推导字段</strong><span>标准模板只写复杂程度与复用程度；修改类型模板只写重用程度与修改类型，不会混用三套字段。</span></div><div class="type-counts"><span v-for="(count, type) in reportTypeCounts" :key="type"><b>{{ type }}</b>{{ count }} 项</span></div></div><div class="panel-actions centered-actions"><button class="button secondary" @click="currentStep = 2"><ArrowLeft :size="16" />返回修改</button><button class="button primary" @click="calculateAndExport"><Download :size="16" />再次下载</button><button class="icon-button" title="新建评估" aria-label="新建评估" @click="resetWorkflow"><Trash2 :size="17" /></button></div></section>
      </div>
    </main>
  </div>
</template>
