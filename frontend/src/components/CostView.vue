<script setup>
import { computed, ref, watch } from 'vue'
import {
  Calculator, FileText, LoaderCircle, Save,
} from 'lucide-vue-next'
import { api } from '../api.js'
import { formatDateTime, formatNumber } from '../format.js'

const props = defineProps({ project: Object, options: { type: Object, default: () => ({}) }, projects: { type: Array, default: () => [] }, templateNames: { type: Object, default: () => ({}) }, templates: { type: Object, default: () => ({}) } })
const emit = defineEmits(['project-loaded', 'open-project', 'navigate', 'toast'])

const parameters = ref(defaultParameters())
const template = ref('standard')
const result = ref(null)
const calculating = ref(false)
const savingVersion = ref(false)
const scheme = ref('standard')
const note = ref('')

const schemes = computed(() => result.value ? [
  { id: 'basic', name: '基础方案', range: '低值 / 保守投入', key: 'low', color: 'basic' },
  { id: 'standard', name: '标准方案', range: '中位 / 推荐方案', key: 'median', color: 'standard' },
  { id: 'full', name: '完整方案', range: '高值 / 充分投入', key: 'high', color: 'full' },
] : [])
const selectedScheme = computed(() => schemes.value.find((item) => item.id === scheme.value) || schemes.value[1] || null)
const isModification = computed(() => template.value === 'modification'
  || props.templates?.[template.value]?.baseTemplateId === 'modification')
const scfValue = computed(() => {
  const p = parameters.value
  if (!isModification.value) return Number(p.applicationFactor)
  return p.applicationFactor * (1 + 0.025 * (p.distributedProcessing + p.performance + p.reliability + p.multipleSites))
    * p.integrityFactor * p.teamFactor
})

function defaultParameters() {
  const source = props.options || {}
  return {
    stageFactor: Number(source.defaultStageFactor ?? 1.21),
    applicationFactor: Number(source.defaultApplicationFactor ?? 1),
    languageFactor: Number(source.defaultLanguageFactor ?? 1),
    productivityMedianHoursPerFp: Number(source.productivityMedianHoursPerFp ?? 6.19),
    hoursPerPersonMonth: Number(source.hoursPerPersonMonth ?? 165.36),
    costPerPersonMonthWan: Number(source.costPerPersonMonthWan ?? 1.2),
    lowProductivityMultiplier: Number(source.lowProductivityMultiplier ?? 0.8),
    highProductivityMultiplier: Number(source.highProductivityMultiplier ?? 1.2),
    distributedProcessing: 0, performance: 0, reliability: 0, multipleSites: 0,
    integrityFactor: 1, teamFactor: 1,
  }
}

function applyProject(project) {
  if (!project) return
  parameters.value = { ...defaultParameters(), ...(project.parameters || {}) }
  template.value = project.project?.templateId || 'standard'
  result.value = project.latestResult || null
}

watch(() => props.project?.project?.id, () => applyProject(props.project), { immediate: true })
watch(() => props.options, (options) => {
  if (!props.project) return
  if (!props.project.project?.parameters && options?.productivityMedianHoursPerFp) parameters.value.productivityMedianHoursPerFp = options.productivityMedianHoursPerFp
}, { deep: true })

function normalizedParameters() {
  return Object.fromEntries(Object.entries(parameters.value).map(([key, value]) => [key, Number(value)]))
}

async function calculate() {
  if (!props.project) return
  calculating.value = true
  try {
    const payload = { template: template.value, parameters: normalizedParameters() }
    result.value = await api(`/api/v1/projects/${props.project.project.id}/estimate`, { method: 'POST', body: payload })
    emit('toast', '费用测算完成，请选择预算方案并保存版本', 'success')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { calculating.value = false }
}

async function saveVersion() {
  if (!result.value) { emit('toast', '请先执行费用测算', 'error'); return }
  savingVersion.value = true
  try {
    await api(`/api/v1/projects/${props.project.project.id}/versions`, { method: 'POST', body: {
      parameters: normalizedParameters(), template: template.value, scheme: scheme.value, note: note.value.trim() || `${selectedScheme.value?.name || '标准方案'} ${new Date().toLocaleDateString('zh-CN')}`,
    } })
    const detail = await api(`/api/v1/projects/${props.project.project.id}`)
    emit('project-loaded', detail)
    applyProject(detail)
    note.value = ''
    emit('toast', '方案版本已保存，正在进入报告中心', 'success')
    setTimeout(() => emit('navigate', 'reports'), 650)
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { savingVersion.value = false }
}

function selectScheme(id) { scheme.value = id }
</script>

<template>
  <div v-if="!project" class="panel empty-block page-empty"><Calculator :size="34" /><strong>请先选择评估项目</strong><span>项目完成功能确认后，可以在此进行确定性规则测算并保存多预算方案。</span><button class="button primary" @click="emit('navigate', 'projects')">选择项目</button></div>
  <div v-else class="view-stack">
    <div class="section-toolbar">
      <div><h2>费用测算与方案管理</h2><p>{{ project.project.name }} · 评估参数与费用方案</p></div>
      <select class="toolbar-select" :value="project.project.id" @change="$event.target.value && emit('open-project', $event.target.value)"><option v-for="item in projects" :key="item.id" :value="item.id">{{ item.name }}</option></select>
    </div>

    <div class="cost-grid">
      <section class="panel parameter-panel">
        <div class="panel-head"><div><h2>评估参数</h2><p>参数来源、默认值与修改均写入计算快照</p></div><span class="badge neutral">规则引擎</span></div>
        <div class="form-grid">
          <label class="field"><span>评估模板</span><select v-model="template"><option v-for="(name, id) in templateNames" :key="id" :value="id">{{ id === project.project.templateId ? project.project.templateName || name : name }}</option></select></label>
          <label v-for="[key, title, group] in [['stageFactor', '规模调整因子 CF · 规模计数时机', 'stageFactors'], ['applicationFactor', '系统类型调整因子 SCF · 应用类型', 'applicationFactors'], ['distributedProcessing', '非功能性特征 · 分布式处理', 'distributedProcessingOptions'], ['performance', '非功能性特征 · 性能', 'performanceOptions'], ['reliability', '非功能性特征 · 可靠性', 'reliabilityOptions'], ['multipleSites', '非功能性特征 · 多重站点', 'multipleSitesOptions'], ['integrityFactor', '完整性级别', 'integrityFactors'], ['languageFactor', '开发语言调整因子 LF · 开发语言', 'languageFactors'], ['teamFactor', '开发团队背景', 'teamFactors']]" :key="key" class="field"><span>{{ title }}</span><select v-model.number="parameters[key]"><option v-for="item in options[group] || []" :key="item.factor" :value="Number(item.factor)">{{ item.label }} · {{ item.factor }}</option></select></label>
          <label class="field"><span>功能点耗时率 PDR 中值（人时/功能点）</span><input v-model.number="parameters.productivityMedianHoursPerFp" type="number" step="0.01" min="0.01" /></label>
          <label class="field"><span>人月折算系数 HM（人时每人月）</span><input v-model.number="parameters.hoursPerPersonMonth" type="number" step="0.01" min="0.01" /></label>
          <label class="field"><span>软件开发基准人月费率 F（万元每人月）</span><input v-model.number="parameters.costPerPersonMonthWan" type="number" step="0.01" min="0.01" /></label>
          <label class="field"><span>PDR 下限系数</span><input v-model.number="parameters.lowProductivityMultiplier" type="number" step="0.01" min="0.01" max="1" /></label>
          <label class="field"><span>PDR 上限系数</span><input v-model.number="parameters.highProductivityMultiplier" type="number" step="0.01" min="1" /></label>
        </div>
        <div class="form-actions"><button class="button primary" :disabled="calculating || !project.project.includedCount" @click="calculate"><LoaderCircle v-if="calculating" class="spin" :size="15" /><Calculator v-else :size="15" />{{ calculating ? '正在测算…' : '执行费用测算' }}</button><span class="hint-text">{{ project.project.includedCount }} 项计入 · {{ project.project.confirmedCount }} 项已确认</span></div>
      </section>

      <section class="panel result-panel">
        <div class="panel-head"><div><h2>测算结果</h2><p>{{ isModification ? '本地化增强/修改口径（结果标识 FP (IFPUG–GB/T 42449—2023-c)）' : 'GB/T 42449-2023 标准功能点口径 + 复用调整' }}</p></div><span v-if="result" class="badge success">已计算</span><span v-else class="badge neutral">等待测算</span></div>
        <div v-if="!result" class="empty-block compact"><Calculator :size="28" /><strong>尚未生成测算结果</strong><span>确认左侧参数后点击“执行费用测算”。</span></div>
        <template v-else>
          <div class="result-metrics">
            <div><span>未调整软件规模 US（功能点）</span><strong>{{ formatNumber(result.usTotal) }}</strong></div>
            <div><span>规模调整因子 CF</span><strong>{{ formatNumber(parameters.stageFactor, 4) }}</strong></div>
            <div><span>系统类型调整因子 SCF</span><strong>{{ formatNumber(scfValue, 4) }}</strong></div>
            <div><span>开发语言调整因子 LF</span><strong>{{ formatNumber(parameters.languageFactor, 4) }}</strong></div>
            <div><span>调整后软件规模 AS（功能点）</span><strong>{{ formatNumber(result.adjustedSize, 4) }}</strong></div>
            <div><span>功能点耗时率 PDR（人时/功能点）</span><strong>{{ formatNumber(parameters.productivityMedianHoursPerFp, 2) }}</strong></div>
            <div><span>软件开发工作量 AE（人时）</span><strong>{{ formatNumber(result.effortHours?.median, 2) }}</strong></div>
            <div><span>人月折算系数 HM（人时每人月）</span><strong>{{ formatNumber(parameters.hoursPerPersonMonth, 2) }}</strong></div>
            <div><span>软件开发基准人月费率 F（万元每人月）</span><strong>{{ formatNumber(parameters.costPerPersonMonthWan, 2) }}</strong></div>
            <div><span>软件开发费用 SDC（万元）</span><strong>{{ formatNumber(result.costWan?.median, 4) }}</strong></div>
          </div>
          <div class="scheme-grid">
            <button v-for="item in schemes" :key="item.id" class="scheme-card" :class="[item.color, { active: scheme === item.id }]" @click="selectScheme(item.id)">
              <div><span>{{ item.range }}</span><strong>{{ item.name }}</strong></div>
              <small>{{ formatNumber(result.effortHours[item.key], 1) }} 工时 · {{ formatNumber(result.personMonths[item.key], 2) }} 人月</small>
              <b>{{ formatNumber(result.costWan[item.key], 4) }} <i>万元</i></b>
            </button>
          </div>
          <div class="save-version-row">
            <label class="field grow"><span>版本说明</span><input v-model.trim="note" placeholder="例如：V1 初始评估 / 客户补充需求后 V2 / 参数调整后 V3" /></label>
            <button class="button primary" :disabled="savingVersion" @click="saveVersion"><LoaderCircle v-if="savingVersion" class="spin" :size="15" /><Save v-else :size="15" />保存为 {{ selectedScheme?.name || '方案' }} 版本</button>
          </div>
        </template>
      </section>
    </div>

    <section class="panel versions-panel">
      <div class="panel-head"><div><h2>方案版本</h2><p>保存功能快照、参数、计算结果和调整原因，后续可人工复核</p></div><span class="badge neutral">{{ project.versions?.length || 0 }} 个版本</span></div>
      <div v-if="!project.versions?.length" class="empty-block compact"><FileText :size="27" /><strong>尚未保存方案版本</strong><span>执行费用测算并保存版本，即可生成一致的正式报告。</span></div>
      <div v-else class="version-list">
        <div v-for="version in project.versions" :key="version.id" class="version-row">
          <span class="version-tag">{{ version.label }}</span><div><strong>{{ version.scheme === 'basic' ? '基础方案' : version.scheme === 'full' ? '完整方案' : '标准方案' }} · {{ formatNumber(version.result?.costWan?.[version.scheme === 'basic' ? 'low' : version.scheme === 'full' ? 'high' : 'median'], 4) }} 万元</strong><span>{{ formatDateTime(version.createdAt) }} · {{ version.note || '无版本说明' }}</span></div><button class="button secondary small" @click="emit('navigate', 'reports')">生成报告</button>
        </div>
      </div>
    </section>
  </div>
</template>
