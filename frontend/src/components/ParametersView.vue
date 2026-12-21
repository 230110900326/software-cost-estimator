<script setup>
import { computed, ref, watch } from 'vue'
import { Info, LoaderCircle, LockKeyhole, Plus, RotateCcw, Save, Trash2 } from 'lucide-vue-next'
import { api, staticPreview as previewMode } from '../api.js'

const props = defineProps({
  options: { type: Object, default: () => ({}) },
  settings: Object,
  staticPreview: Boolean,
})
const emit = defineEmits(['settings-updated', 'toast'])

const factorGroups = [
  { key: 'stageFactors', title: '阶段因子', desc: '按评估所处阶段选择阶段调整系数' },
  { key: 'applicationFactors', title: '应用类型因子', desc: '按被评估软件的应用类型选择系数' },
  { key: 'languageFactors', title: '开发语言因子', desc: '按实现技术栈选择开发语言系数' },
]

const fallback = {
  stageFactors: [{ label: '估算中期', factor: 1.21 }],
  applicationFactors: [{ label: '业务处理', factor: 1 }],
  languageFactors: [{ label: 'JAVA、C++、C#、ASP.NET、PYTHON及其他同级别语言/平台', factor: 1 }],
}

const form = ref(clonePricing(props.settings?.pricing || props.options || fallback))
const saving = ref(false)
const resetting = ref(false)
const baseline = ref(JSON.stringify(form.value))
const dirty = computed(() => JSON.stringify(form.value) !== baseline.value)

function clonePricing(source) {
  const input = source || {}
  return {
    stageFactors: cloneFactors(input.stageFactors, fallback.stageFactors),
    applicationFactors: cloneFactors(input.applicationFactors, fallback.applicationFactors),
    languageFactors: cloneFactors(input.languageFactors, fallback.languageFactors),
  }
}

function cloneFactors(list, fallbackList) {
  const rows = Array.isArray(list) && list.length ? list : fallbackList
  return rows.map((item) => ({ label: item.label ?? '', factor: Number(item.factor ?? 1) }))
}

function syncFromServer() {
  form.value = clonePricing(props.settings?.pricing || props.options || fallback)
  baseline.value = JSON.stringify(form.value)
}

watch(() => props.settings?.pricing, syncFromServer)
watch(() => props.options, syncFromServer, { deep: true })

const standard = computed(() => props.settings?.standard || null)

function addFactor(group) {
  if (form.value[group.key].length >= 30) {
    emit('toast', '每类因子最多保留 30 项', 'error')
    return
  }
  const lastFactor = Number(form.value[group.key].at(-1)?.factor || 1)
  form.value[group.key].push({ label: '', factor: Number.isFinite(lastFactor) ? lastFactor : 1 })
}

function removeFactor(group, index) {
  if (form.value[group.key].length <= 1) {
    emit('toast', '每类因子至少需要保留一项', 'error')
    return
  }
  form.value[group.key].splice(index, 1)
}

function validate() {
  for (const group of factorGroups) {
    const seen = new Set()
    for (const row of form.value[group.key]) {
      if (!row.label || !String(row.label).trim()) return `${group.title}的因子名称不能为空`
      const value = Number(row.factor)
      if (!Number.isFinite(value) || value <= 0) return `${group.title}的系数必须是大于 0 的数字`
      const key = value.toFixed(8)
      if (seen.has(key)) return `${group.title}中存在重复系数，请合并或修改`
      seen.add(key)
    }
  }
  return ''
}

function payload() {
  return {
    stageFactors: form.value.stageFactors.map((item) => ({ label: item.label.trim(), factor: Number(item.factor) })),
    applicationFactors: form.value.applicationFactors.map((item) => ({ label: item.label.trim(), factor: Number(item.factor) })),
    languageFactors: form.value.languageFactors.map((item) => ({ label: item.label.trim(), factor: Number(item.factor) })),
  }
}

async function save() {
  const error = validate()
  if (error) { emit('toast', error, 'error'); return }
  if (props.staticPreview || previewMode) { emit('toast', '当前为静态预览，无法保存设置', 'error'); return }
  saving.value = true
  try {
    const updated = await api('/api/v1/settings/pricing', { method: 'PUT', body: payload() })
    form.value = clonePricing(updated)
    baseline.value = JSON.stringify(form.value)
    emit('settings-updated', updated)
    emit('toast', '计价参数已保存，新测算与报告将使用最新配置', 'success')
  } catch (exception) {
    emit('toast', exception.message, 'error')
  } finally { saving.value = false }
}

async function resetDefaults() {
  if (props.staticPreview || previewMode) { emit('toast', '当前为静态预览，无法恢复默认参数', 'error'); return }
  resetting.value = true
  try {
    const updated = await api('/api/v1/settings/pricing/reset', { method: 'POST' })
    form.value = clonePricing(updated)
    baseline.value = JSON.stringify(form.value)
    emit('settings-updated', updated)
    emit('toast', '已恢复标准模板默认参数', 'success')
  } catch (exception) {
    emit('toast', exception.message, 'error')
  } finally { resetting.value = false }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar">
      <div><h2>计价参数</h2><p>阶段因子、应用类型因子、开发语言因子的选项与系数可在此维护；生产率与费率已由各地区模板单独设置。</p></div>
      <div class="toolbar-actions">
        <button class="button secondary" :disabled="resetting || saving" @click="resetDefaults"><RotateCcw :size="14" />恢复默认</button>
        <button class="button primary" :disabled="saving || resetting || (!dirty && !staticPreview)" @click="save"><LoaderCircle v-if="saving" class="spin" :size="14" /><Save v-else :size="14" />{{ saving ? '正在保存…' : '保存参数' }}</button>
      </div>
    </div>

    <div class="info-banner">
      <Info :size="17" />
      <div>
        <strong>标准与参数边界</strong>
        <span>所有功能规模测量均按 GB/T 42449-2023 / ISO/IEC 20926:2009 的 ILF/EIF/EI/EO/EQ 分类、复杂度表和权重计算，标准表已锁定不可覆盖；本页仅配置标准之外的组织计价参数。</span>
      </div>
    </div>

    <div v-if="standard" class="standard-lock-strip">
      <span class="badge primary"><LockKeyhole :size="12" />标准规则锁定</span>
      <strong>{{ standard.code }}</strong>
      <span>功能规模结果标识：<code>{{ standard.reportLabel }}</code></span>
    </div>

    <div class="factor-grid">
      <section v-for="group in factorGroups" :key="group.key" class="panel factor-panel">
        <div class="panel-head">
          <div><h2>{{ group.title }}</h2><p>{{ group.desc }}</p></div>
          <span class="badge neutral">{{ form[group.key].length }} 项</span>
        </div>
        <div class="factor-edit-list">
          <div v-for="(row, index) in form[group.key]" :key="`${group.key}-${index}`" class="factor-edit-row">
            <input v-model.trim="row.label" class="factor-label-input" type="text" maxlength="100" :placeholder="`${group.title}名称`" :aria-label="`${group.title}名称`" />
            <input v-model.number="row.factor" class="factor-value-input" type="number" step="0.01" min="0.01" :aria-label="`${group.title}系数`" />
            <button class="icon-button danger" :disabled="form[group.key].length <= 1" :title="`删除${group.title}`" @click="removeFactor(group, index)"><Trash2 :size="13" /></button>
          </div>
          <button class="button secondary small add-factor-button" @click="addFactor(group)"><Plus :size="13" />添加{{ group.title }}</button>
        </div>
      </section>
    </div>
  </div>
</template>
