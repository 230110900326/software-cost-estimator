<script setup>
import { ref, watch } from 'vue'
import { Calculator, LoaderCircle, Save, Wallet } from 'lucide-vue-next'
import { api } from '../api.js'
import { formatDateTime, formatNumber } from '../format.js'

const props = defineProps({ projects: { type: Array, default: () => [] }, project: Object, staticPreview: Boolean })
const emit = defineEmits(['toast', 'navigate'])
const selectedId = ref('')
const budget = ref(blankBudget())
const versions = ref([])
const loading = ref(false)
const saving = ref(false)
const tiers = [
  { key: 'lowWan', estimate: 'low', label: '下限' },
  { key: 'medianWan', estimate: 'median', label: '中值' },
  { key: 'highWan', estimate: 'high', label: '上限' },
]

function blankBudget() { return { lowWan: '', medianWan: '', highWan: '', note: '' } }
function display(value) { return value == null || value === '' ? '—' : formatNumber(value, 4) }
function hasEstimate(version, tier) { return version.result?.costWan?.[tier.estimate] != null }

watch([() => props.projects, () => props.project?.project?.id], ([projects, current]) => {
  if (!projects.length) { selectedId.value = ''; versions.value = []; return }
  if (!projects.some((item) => item.id === selectedId.value)) selectedId.value = current || projects[0].id
}, { immediate: true })

watch(selectedId, async (id) => {
  budget.value = blankBudget()
  versions.value = []
  if (!id || props.staticPreview) return
  loading.value = true
  try {
    const [record, saved] = await Promise.all([
      api(`/api/v1/projects/${id}/budget`), api(`/api/v1/projects/${id}/versions`),
    ])
    if (selectedId.value !== id) return
    budget.value = {
      lowWan: record.lowWan ?? '', medianWan: record.medianWan ?? '',
      highWan: record.highWan ?? '', note: record.note ?? '',
    }
    versions.value = saved
  } catch (error) { emit('toast', error.message, 'error') }
  finally { if (selectedId.value === id) loading.value = false }
}, { immediate: true })

async function save() {
  const values = tiers.map(({ key }) => Number(budget.value[key]))
  if (tiers.some(({ key }) => budget.value[key] === '') || values.some((value) => !Number.isFinite(value) || value < 0)
    || values[0] > values[1] || values[1] > values[2]) {
    emit('toast', '请填写下限、中值、上限，且满足下限 ≤ 中值 ≤ 上限', 'error'); return
  }
  const id = selectedId.value
  saving.value = true
  try {
    const saved = await api(`/api/v1/projects/${id}/budget`, {
      method: 'PUT', body: { lowWan: values[0], medianWan: values[1], highWan: values[2], note: budget.value.note },
    })
    if (selectedId.value === id) budget.value = { ...saved }
    emit('toast', '三档预算已保存', 'success')
  } catch (error) { emit('toast', error.message, 'error') }
  finally { saving.value = false }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar">
      <div><h2>预算管理</h2><p>设置项目费用区间，并与评估方案的三档估算值对照。</p></div>
      <select v-if="projects.length" v-model="selectedId" class="toolbar-select" aria-label="选择预算项目"><option v-for="item in projects" :key="item.id" :value="item.id">{{ item.name }}</option></select>
    </div>
    <div v-if="!projects.length" class="panel empty-block page-empty"><Wallet :size="30" /><strong>暂无评估项目</strong><button class="button primary" @click="emit('navigate', 'import')">创建项目</button></div>
    <template v-else>
      <section class="panel">
        <div class="panel-head"><div><h2>项目预算</h2><p>金额单位：万元</p></div><span v-if="loading" class="badge neutral">加载中</span></div>
        <div class="form-grid budget-form">
          <label v-for="tier in tiers" :key="tier.key" class="field"><span>预算{{ tier.label }}（万元）</span><input v-model="budget[tier.key]" type="number" min="0" step="0.0001" /></label>
          <label class="field budget-note"><span>预算说明</span><textarea v-model="budget.note" maxlength="500" rows="2" placeholder="预算依据或调整原因"></textarea></label>
        </div>
        <div class="form-actions"><button class="button primary" :disabled="saving || loading || staticPreview" @click="save"><LoaderCircle v-if="saving" class="spin" :size="15" /><Save v-else :size="15" />保存预算</button></div>
      </section>
      <section class="budget-summary" aria-label="预算区间">
        <div v-for="tier in tiers" :key="tier.key"><span>预算{{ tier.label }}</span><strong>{{ display(budget[tier.key]) }}</strong><small>万元</small></div>
      </section>
      <section class="panel">
        <div class="panel-head"><div><h2>方案对照</h2><p>各版本低、中、高估算值按相同档位与预算对照。</p></div><span class="badge neutral">{{ versions.length }} 个版本</span></div>
        <div v-if="!versions.length" class="empty-block compact"><Calculator :size="27" /><strong>尚无评估方案</strong><span>完成费用测算并保存版本后，可在此对照预算。</span><button class="button secondary small" @click="emit('navigate', 'cost')">前往费用测算</button></div>
        <div v-else class="table-wrap"><table class="projects-table budget-table"><thead><tr><th>版本</th><th>估算下限</th><th>估算中值</th><th>估算上限</th><th>保存时间</th><th>说明</th></tr></thead><tbody>
          <tr v-for="version in versions" :key="version.id"><td><span class="version-tag">{{ version.label }}</span></td><td v-for="tier in tiers" :key="tier.key" :class="{ 'budget-over': budget[tier.key] !== '' && hasEstimate(version, tier) && Number(version.result.costWan[tier.estimate]) > Number(budget[tier.key]) }">{{ display(version.result?.costWan?.[tier.estimate]) }}<small v-if="budget[tier.key] !== '' && hasEstimate(version, tier)" class="table-sub">{{ Number(version.result.costWan[tier.estimate]) > Number(budget[tier.key]) ? '超出' : '差额' }} {{ display(Math.abs(Number(budget[tier.key]) - Number(version.result.costWan[tier.estimate]))) }}</small></td><td>{{ formatDateTime(version.createdAt) }}</td><td>{{ version.note || '—' }}</td></tr>
        </tbody></table></div>
      </section>
    </template>
  </div>
</template>
