<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { LoaderCircle, Plus, RotateCcw, Save, Trash2, X } from 'lucide-vue-next'
import { api } from '../api.js'

const props = defineProps({ options: { type: Object, default: () => ({}) }, staticPreview: Boolean })
const emit = defineEmits(['toast', 'templates-updated'])
const selected = ref('')
const presets = ref({})
const form = ref({})
const loading = ref(false)
const saving = ref(false)
const isNew = computed(() => selected.value === '__new__')
const numeric = [
  ['productivityMedianHoursPerFp', '功能点耗时率 PDR 中值（人时/功能点）'],
  ['hoursPerPersonMonth', '人月折算系数 HM（人时每人月）'],
  ['costPerPersonMonthWan', '软件开发基准人月费率 F（万元每人月）'],
  ['lowProductivityMultiplier', 'PDR 下限系数'],
  ['highProductivityMultiplier', 'PDR 上限系数'],
]
const choices = [
  ['stageFactor', '规模调整因子 CF · 规模计数时机', 'stageFactors'],
  ['applicationFactor', '系统类型调整因子 SCF · 应用类型', 'applicationFactors'],
  ['distributedProcessing', '非功能性特征 · 分布式处理', 'distributedProcessingOptions'],
  ['performance', '非功能性特征 · 性能', 'performanceOptions'],
  ['reliability', '非功能性特征 · 可靠性', 'reliabilityOptions'],
  ['multipleSites', '非功能性特征 · 多重站点', 'multipleSitesOptions'],
  ['integrityFactor', '完整性级别', 'integrityFactors'],
  ['languageFactor', '开发语言调整因子 LF · 开发语言', 'languageFactors'],
  ['teamFactor', '开发团队背景', 'teamFactors'],
]

watch(selected, (id) => { if (id !== '__new__') form.value = { ...(presets.value[id] || {}) } })

function createNew() {
  const source = presets.value[selected.value] || presets.value[firstPresetId()]
    || { name: '新建模板', baseTemplateId: 'standard' }
  form.value = { ...source, name: `${source.name} 副本`, builtIn: false }
  selected.value = '__new__'
}

function firstPresetId() { return Object.keys(presets.value)[0] || '' }

function cancelNew() { selected.value = firstPresetId() }

async function load() {
  if (props.staticPreview) return
  loading.value = true
  try {
    presets.value = await api('/api/v1/settings/templates')
    if (!presets.value[selected.value] && !isNew.value) selected.value = firstPresetId()
    form.value = { ...(presets.value[selected.value] || {}) }
  } catch (error) { emit('toast', error.message, 'error') }
  finally { loading.value = false }
}
onMounted(load)

async function update(reset = false) {
  if (!reset && !String(form.value.name || '').trim()) { emit('toast', '请填写模板名称', 'error'); return }
  saving.value = true
  try {
    const id = selected.value
    const saved = reset
      ? await api(`/api/v1/settings/templates/${id}/reset`, { method: 'POST' })
      : await api(isNew.value ? '/api/v1/settings/templates' : `/api/v1/settings/templates/${id}`, {
          method: isNew.value ? 'POST' : 'PUT',
          body: { name: String(form.value.name).trim(), baseTemplateId: form.value.baseTemplateId,
            ...Object.fromEntries([...numeric.map(([key]) => key), ...choices.map(([key]) => key)]
              .map((key) => [key, Number(form.value[key])])) },
        })
    presets.value = { ...presets.value, [saved.id]: saved }
    selected.value = saved.id
    form.value = { ...saved }
    emit('templates-updated')
    emit('toast', reset ? '模板参数已恢复默认' : '模板已保存，创建项目时可选择', 'success')
  } catch (error) { emit('toast', error.message, 'error') }
  finally { saving.value = false }
}

async function remove() {
  const id = selected.value
  if (!window.confirm(`确定删除「${presets.value[id]?.name}」？此操作无法撤销。`)) return
  saving.value = true
  try {
    await api(`/api/v1/settings/templates/${id}`, { method: 'DELETE' })
    const next = { ...presets.value }
    delete next[id]
    presets.value = next
    selected.value = firstPresetId()
    emit('templates-updated')
    emit('toast', '模板已删除', 'success')
  } catch (error) { emit('toast', error.message, 'error') }
  finally { saving.value = false }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar"><div><h2>评估模板设置</h2><p>设置创建项目时选择的评估模板预设。已建项目与历史版本不随预设变化。</p></div><button class="button secondary small" :disabled="loading || saving || staticPreview || isNew" @click="createNew"><Plus :size="14" />新增模板</button></div>
    <div class="template-tabs" role="tablist" aria-label="评估模板">
      <button v-for="(preset, id) in presets" :key="id" type="button" role="tab" :aria-selected="selected === id" :class="{ active: selected === id }" @click="selected = id">{{ preset.name }}</button>
      <button v-if="isNew" type="button" role="tab" aria-selected="true" class="active">新增模板</button>
    </div>
    <section class="panel">
      <div class="panel-head"><h2>{{ form.name || '模板名称' }}</h2><div class="toolbar-actions"><button v-if="isNew" class="button secondary small" :disabled="saving" @click="cancelNew"><X :size="14" />取消</button><button v-if="!isNew && !form.builtIn" class="button secondary small" :disabled="loading || saving || staticPreview" @click="remove"><Trash2 :size="14" />删除模板</button><button v-if="!isNew && form.builtIn" class="button secondary small" :disabled="loading || saving || staticPreview" @click="update(true)"><RotateCcw :size="14" />恢复默认</button><button class="button primary small" :disabled="loading || saving || staticPreview" @click="update(false)"><LoaderCircle v-if="saving" class="spin" :size="14" /><Save v-else :size="14" />{{ isNew ? '创建模板' : '保存修改' }}</button></div></div>
      <div v-if="loading" class="empty-block compact"><LoaderCircle class="spin" :size="24" />加载模板中…</div>
      <div v-else class="form-grid template-form">
        <label class="field template-name-field"><span>模板名称 *</span><input v-model.trim="form.name" maxlength="100" placeholder="例如：江西省软件造价评估模板" /></label>
        <label v-for="[key, title, group] in choices" :key="key" class="field"><span>{{ title }}</span><select v-model.number="form[key]"><option v-for="item in options[group] || []" :key="item.factor" :value="Number(item.factor)">{{ item.label }} · {{ item.factor }}</option><option v-if="!(options[group] || []).some(item => Number(item.factor) === Number(form[key]))" :value="Number(form[key])">{{ form[key] }}</option></select></label>
        <label v-for="[key, title] in numeric" :key="key" class="field"><span>{{ title }}</span><input v-model.number="form[key]" type="number" :min="key === 'highProductivityMultiplier' ? 1 : 0.0001" :max="key === 'lowProductivityMultiplier' ? 1 : undefined" step="0.01" /></label>
      </div>
    </section>
  </div>
</template>
