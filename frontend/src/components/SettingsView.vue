<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { Bot, Database, FolderOpen, RefreshCw, Server, CheckCircle2, CircleAlert, LockKeyhole, Save, RotateCcw, LoaderCircle, ShieldCheck } from 'lucide-vue-next'
import { api, staticPreview as previewMode } from '../api.js'

const props = defineProps({
  info: Object,
  options: { type: Object, default: () => ({}) },
  settings: Object,
  templateNames: { type: Object, default: () => ({}) },
  staticPreview: Boolean,
})
const emit = defineEmits(['toast', 'settings-updated'])

const localInfo = ref(props.info || null)
const loading = ref(false)
const saving = ref(false)
const resetting = ref(false)

const fallbackStandard = {
  code: 'GB/T 42449-2023 / ISO/IEC 20926:2009',
  title: '系统与软件工程 功能规模测量 IFPUG 方法',
  reportLabel: 'FP (IFPUG–GB/T 42449—2023)',
  localAdaptationLabel: 'FP (IFPUG–GB/T 42449—2023-c)',
  locked: true,
  weights: {
    ILF: { LOW: 7, MEDIUM: 10, HIGH: 15 },
    EIF: { LOW: 5, MEDIUM: 7, HIGH: 10 },
    EI: { LOW: 3, MEDIUM: 4, HIGH: 6 },
    EO: { LOW: 4, MEDIUM: 5, HIGH: 7 },
    EQ: { LOW: 3, MEDIUM: 4, HIGH: 6 },
  },
  dataComplexity: {
    columns: ['1~19 DET', '20~50 DET', '>50 DET'],
    rows: [
      { label: '1 RET', values: ['低', '低', '中'] },
      { label: '2~5 RET', values: ['低', '中', '高'] },
      { label: '>5 RET', values: ['中', '高', '高'] },
    ],
  },
  eiComplexity: {
    columns: ['1~4 DET', '5~15 DET', '>15 DET'],
    rows: [
      { label: '0~1 FTR', values: ['低', '低', '中'] },
      { label: '2 FTR', values: ['低', '中', '高'] },
      { label: '>2 FTR', values: ['中', '高', '高'] },
    ],
  },
  eoEqComplexity: {
    columns: ['1~5 DET', '6~19 DET', '>19 DET'],
    rows: [
      { label: '0~1 FTR', values: ['低', '低', '中'] },
      { label: '2~3 FTR', values: ['低', '中', '高'] },
      { label: '>3 FTR', values: ['中', '高', '高'] },
    ],
  },
  notes: [
    'EQ 至少引用一个数据功能（FTR≥1）',
    '数据功能复杂度由 RET 与 DET 确定，事务功能复杂度由 FTR 与 DET 确定',
  ],
}

const standard = computed(() => props.settings?.standard || fallbackStandard)
const standardTables = computed(() => [
  { title: '数据功能复杂度（ILF / EIF）', table: standard.value.dataComplexity },
  { title: '外部输入复杂度（EI）', table: standard.value.eiComplexity },
  { title: '外部输出 / 外部查询复杂度（EO / EQ）', table: standard.value.eoEqComplexity },
])
const weightRows = computed(() => {
  const weights = standard.value.weights || {}
  return ['ILF', 'EIF', 'EI', 'EO', 'EQ'].map((type) => ({
    type,
    low: weights[type]?.LOW ?? '—',
    medium: weights[type]?.MEDIUM ?? '—',
    high: weights[type]?.HIGH ?? '—',
  }))
})

const general = ref(cloneGeneral(props.settings?.general || props.options || {}))
const baseline = ref(JSON.stringify(general.value))
const dirty = computed(() => JSON.stringify(general.value) !== baseline.value)

function cloneGeneral(source) {
  const input = source || {}
  return {
    defaultTemplate: input.defaultTemplate || 'standard',
    defaultStageFactor: Number(input.defaultStageFactor ?? 1.21),
    defaultApplicationFactor: Number(input.defaultApplicationFactor ?? 1),
    defaultLanguageFactor: Number(input.defaultLanguageFactor ?? 1),
  }
}

function syncGeneral() {
  general.value = cloneGeneral(props.settings?.general || props.options || {})
  baseline.value = JSON.stringify(general.value)
}

watch(() => props.settings?.general, syncGeneral)
watch(() => props.options, syncGeneral, { deep: true })
watch(() => props.info, (value) => { if (value) localInfo.value = value })

async function load() {
  loading.value = true
  try { localInfo.value = await api('/api/v1/system-info') }
  catch (exception) { emit('toast', exception.message, 'error') }
  finally { loading.value = false }
}

onMounted(() => { if (!localInfo.value && !previewMode && !props.staticPreview) load() })

async function saveGeneral() {
  if (props.staticPreview || previewMode) { emit('toast', '当前为静态预览，无法保存设置', 'error'); return }
  saving.value = true
  try {
    const updated = await api('/api/v1/settings/general', { method: 'PUT', body: {
      defaultTemplate: general.value.defaultTemplate,
      defaultStageFactor: Number(general.value.defaultStageFactor),
      defaultApplicationFactor: Number(general.value.defaultApplicationFactor),
      defaultLanguageFactor: Number(general.value.defaultLanguageFactor),
    } })
    general.value = cloneGeneral(updated)
    baseline.value = JSON.stringify(general.value)
    emit('settings-updated', updated)
    emit('toast', '默认设置已保存，新建项目与评估流程将使用最新默认值', 'success')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { saving.value = false }
}

async function resetGeneral() {
  if (props.staticPreview || previewMode) { emit('toast', '当前为静态预览，无法恢复默认设置', 'error'); return }
  resetting.value = true
  try {
    const updated = await api('/api/v1/settings/general/reset', { method: 'POST' })
    general.value = cloneGeneral(updated)
    baseline.value = JSON.stringify(general.value)
    emit('settings-updated', updated)
    emit('toast', '已恢复默认评估设置', 'success')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { resetting.value = false }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar">
      <div><h2>系统设置</h2><p>配置默认评估口径、查看强制遵循的 GB/T 42449-2023 标准规则与服务运行状态。</p></div>
      <button class="button secondary" :disabled="loading || staticPreview" @click="load"><RefreshCw :size="14" />刷新状态</button>
    </div>

    <section class="panel">
      <div class="panel-head">
        <div><h2>默认评估设置</h2><p>新建项目或未保存参数时采用这些默认值；已保存方案版本继续使用各自快照。</p></div>
        <div class="toolbar-actions">
          <button class="button secondary small" :disabled="resetting || saving" @click="resetGeneral"><RotateCcw :size="13" />恢复默认</button>
          <button class="button primary small" :disabled="saving || resetting || !dirty" @click="saveGeneral"><LoaderCircle v-if="saving" class="spin" :size="13" /><Save v-else :size="13" />保存设置</button>
        </div>
      </div>
      <div class="form-grid settings-form-grid">
        <label class="field"><span>默认评估模板</span>
          <select v-model="general.defaultTemplate">
            <option v-for="(name, id) in templateNames" :key="id" :value="id">{{ name }}</option>
          </select>
        </label>
        <label class="field"><span>默认阶段因子</span>
          <select v-model.number="general.defaultStageFactor">
            <option v-for="item in options.stageFactors || []" :key="item.factor" :value="Number(item.factor)">{{ item.label }} · {{ item.factor }}</option>
          </select>
        </label>
        <label class="field"><span>默认应用类型因子</span>
          <select v-model.number="general.defaultApplicationFactor">
            <option v-for="item in options.applicationFactors || []" :key="item.factor" :value="Number(item.factor)">{{ item.label }} · {{ item.factor }}</option>
          </select>
        </label>
        <label class="field"><span>默认开发语言因子</span>
          <select v-model.number="general.defaultLanguageFactor">
            <option v-for="item in options.languageFactors || []" :key="item.factor" :value="Number(item.factor)">{{ item.label }} · {{ item.factor }}</option>
          </select>
        </label>
      </div>
    </section>

    <section class="panel">
      <div class="panel-head">
        <div><h2>功能规模测量标准</h2><p>{{ standard.title }}</p></div>
        <span class="badge success"><LockKeyhole :size="12" />强制遵循 · 只读</span>
      </div>
      <div class="standard-overview">
        <div class="standard-code-card">
          <span class="metric-icon green"><ShieldCheck :size="19" /></span>
          <div><small>执行标准</small><strong>{{ standard.code }}</strong><p>所有功能点测算均采用标准复杂度表与权重；不可在系统设置中覆盖。</p></div>
        </div>
        <div class="standard-labelline">
          <span>标准结果报告标识</span><code>{{ standard.reportLabel }}</code>
          <span>本地化调整标识</span><code>{{ standard.localAdaptationLabel || standard.reportLabel + '-c' }}</code>
        </div>
      </div>
      <div class="standard-table-grid">
        <div class="standard-table-block">
          <h3>功能点权重（低 / 中 / 高）</h3>
          <table class="simple-data-table">
            <thead><tr><th>类型</th><th>低</th><th>中</th><th>高</th></tr></thead>
            <tbody><tr v-for="row in weightRows" :key="row.type"><td><strong>{{ row.type }}</strong></td><td>{{ row.low }}</td><td>{{ row.medium }}</td><td>{{ row.high }}</td></tr></tbody>
          </table>
        </div>
        <div v-for="item in standardTables" :key="item.title" class="standard-table-block">
          <h3>{{ item.title }}</h3>
          <table class="simple-data-table">
            <thead><tr><th></th><th v-for="column in item.table.columns" :key="column">{{ column }}</th></tr></thead>
            <tbody><tr v-for="row in item.table.rows" :key="row.label"><td>{{ row.label }}</td><td v-for="(value, index) in row.values" :key="index">{{ value }}</td></tr></tbody>
          </table>
        </div>
      </div>
      <div class="standard-notes">
        <div v-for="note in standard.notes || []" :key="note"><CheckCircle2 :size="13" /><span>{{ note }}</span></div>
      </div>
    </section>

    <div v-if="localInfo" class="settings-card-grid">
      <section class="panel setting-detail"><span class="metric-icon blue"><Server :size="19" /></span><div><small>评估服务</small><h3>Spring Boot 模块化单体</h3><p>REST API、文件解析、规则计算、报告生成均在同一服务中运行。</p><span class="badge success"><CheckCircle2 :size="12" />服务已连接</span></div></section>
      <section class="panel setting-detail"><span class="metric-icon green"><Database :size="19" /></span><div><small>结构化业务数据</small><h3>{{ localInfo.storageMode }}</h3><p>保存项目、功能项、人工变更、方案版本、报告记录、系统设置和操作日志。</p><code>{{ localInfo.databaseUrl }}</code></div></section>
      <section class="panel setting-detail"><span class="metric-icon amber"><Bot :size="19" /></span><div><small>智能识别与拆分</small><h3>阿里云百炼 · 千问</h3><p>当前模型：<code>{{ localInfo.modelLabel }}</code></p><span class="badge" :class="localInfo.aiConfigured ? 'success' : 'neutral'"><CheckCircle2 v-if="localInfo.aiConfigured" :size="12" /><CircleAlert v-else :size="12" />{{ localInfo.aiConfigured ? '服务已启用' : '服务未配置' }}</span></div></section>
      <section class="panel setting-detail"><span class="metric-icon purple"><FolderOpen :size="19" /></span><div><small>文件存储</small><h3>上传与报告目录</h3><p>客户原始文件与生成报告分开存储，项目删除时同步清理关联文件。</p><code>{{ localInfo.uploadDir }}</code><code>{{ localInfo.reportDir }}</code></div></section>
    </div>
    <section v-if="localInfo" class="panel stats-line"><div><span>项目</span><strong>{{ localInfo.projectCount }}</strong></div><div><span>方案版本</span><strong>{{ localInfo.versionCount }}</strong></div><div><span>报告文件</span><strong>{{ localInfo.reportCount }}</strong></div><div><span>追溯方式</span><strong>操作日志 + 字段变更</strong></div></section>
  </div>
</template>
