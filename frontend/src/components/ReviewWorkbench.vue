<script setup>
import { computed, ref, watch } from 'vue'
import {
  ArrowRight, Check, CheckCircle2, CircleAlert, Filter, GitMerge, LoaderCircle, RotateCcw,
  Save, Search, Sparkles, WandSparkles,
} from 'lucide-vue-next'
import { api } from '../api.js'
import { categoryLabel } from '../format.js'

const props = defineProps({ project: Object, mode: { type: String, default: 'identify' }, busy: Boolean })
const emit = defineEmits(['project-loaded', 'navigate', 'toast'])

const features = ref([])
const selectedId = ref('')
const filter = ref('all')
const search = ref('')
const selection = ref(new Set())
const dirty = ref(new Set())
const editReason = ref('')
const saving = ref(false)
const aiRunning = ref(false)
const aiProgress = ref({ done: 0, total: 0 })

const filterOptions = [['all', '全部'], ['pending', '待确认'], ['insufficient', '信息不足'], ['confirmed', '已确认'], ['excluded', '不计入']]

watch(() => props.project?.project?.id, (id) => {
  features.value = props.project?.features ? props.project.features.map((item) => ({ ...item, analysis: { ...(item.analysis || {}) } })) : []
  selectedId.value = features.value[0]?.id || ''
  selection.value = new Set(); dirty.value = new Set(); search.value = ''; editReason.value = ''
  filter.value = props.mode === 'review' ? 'pending' : 'all'
}, { immediate: true })

watch(() => props.mode, (mode) => {
  filter.value = mode === 'review' ? 'pending' : 'all'
})

const selectedFeature = computed(() => features.value.find((item) => item.id === selectedId.value) || null)
const counts = computed(() => {
  const included = features.value.filter((item) => item.included)
  return {
    total: features.value.length,
    pending: included.filter((item) => item.identificationStatus !== 'CONFIRMED').length,
    insufficient: included.filter((item) => item.identificationStatus === 'INSUFFICIENT_INFORMATION').length,
    confirmed: included.filter((item) => item.identificationStatus === 'CONFIRMED').length,
    excluded: features.value.filter((item) => !item.included).length,
  }
})
const filtered = computed(() => features.value.filter((feature) => {
  const matchesFilter = filter.value === 'all' || (filter.value === 'pending' && feature.included && feature.identificationStatus !== 'CONFIRMED') || (filter.value === 'insufficient' && feature.identificationStatus === 'INSUFFICIENT_INFORMATION') || (filter.value === 'confirmed' && feature.identificationStatus === 'CONFIRMED') || (filter.value === 'excluded' && !feature.included)
  const query = search.value.trim().toLowerCase()
  const matchesSearch = !query || [feature.code, feature.systemName, feature.subsystemName, feature.moduleLevel2, feature.countingItemName, feature.originalDescription, feature.sourceFile].some((value) => String(value || '').toLowerCase().includes(query))
  return matchesFilter && matchesSearch
}))
const selectedCount = computed(() => selection.value.size)
const aiCandidateIds = computed(() => {
  const pool = features.value.filter((item) => item.included && item.identificationStatus !== 'CONFIRMED')
  const selectedPool = selection.value.size ? pool.filter((item) => selection.value.has(item.id)) : pool
  return selectedPool.map((item) => item.id)
})

function resetFromResponse(response) {
  if (response.features) features.value = response.features.map((item) => ({ ...item, analysis: { ...(item.analysis || {}) } }))
  if (response.project) emit('project-loaded', response.project)
  dirty.value = new Set(); selection.value = new Set(); editReason.value = ''
  if (!features.value.some((item) => item.id === selectedId.value)) selectedId.value = features.value[0]?.id || ''
}

function markDirty(id) { dirty.value = new Set([...dirty.value, id]) }
function changeFilter(key) { filter.value = key; selection.value = new Set() }
function chooseFeature(id) { selectedId.value = id }
function toggleChecked(id) {
  const next = new Set(selection.value)
  next.has(id) ? next.delete(id) : next.add(id)
  selection.value = next
}
function toggleAllVisible() {
  const shouldSelect = filtered.value.some((item) => !selection.value.has(item.id))
  const next = new Set(selection.value)
  for (const item of filtered.value) shouldSelect ? next.add(item.id) : next.delete(item.id)
  selection.value = next
}

function toPatch(feature, confirm = false) {
  return {
    id: feature.id, systemName: feature.systemName, subsystemName: feature.subsystemName,
    moduleLevel1: feature.moduleLevel1, moduleLevel2: feature.moduleLevel2, moduleLevel3: feature.moduleLevel3,
    moduleLevel4: feature.moduleLevel4, originalDescription: feature.originalDescription,
    countingItemName: feature.countingItemName, functionCategory: feature.functionCategory,
    complexityLevel: feature.complexityLevel, reuseLevel: feature.reuseLevel,
    modificationType: feature.modificationType, remark: feature.remark, included: feature.included,
    quantity: feature.quantity || 1, confirm, reason: editReason.value.trim() || '功能识别工作台人工处理',
  }
}

async function savePatches(patches, confirmIds = [], successMessage = '修改已保存') {
  if (!patches.length) return
  saving.value = true
  try {
    const response = await api(`/api/v1/projects/${props.project.project.id}/features/save`, {
      method: 'POST', body: { features: patches.map((feature) => toPatch(feature, confirmIds.includes(feature.id))), reason: editReason.value.trim(), confirm: false },
    })
    resetFromResponse(response)
    const allConfirmed = features.value.some((item) => item.included)
      && features.value.filter((item) => item.included).every((item) => item.identificationStatus === 'CONFIRMED')
    if (confirmIds.length && allConfirmed) {
      emit('toast', '全部功能项已确认，正在进入费用测算', 'success')
      setTimeout(() => emit('navigate', 'cost'), 650)
    } else {
      emit('toast', successMessage, 'success')
    }
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { saving.value = false }
}

async function saveDirty() {
  const patches = features.value.filter((item) => dirty.value.has(item.id))
  if (!patches.length) { emit('toast', '当前没有待保存的修改', 'info'); return }
  await savePatches(patches, [], '修改已保存，状态更新为待人工确认')
}

async function confirmFeature(feature) {
  if (!feature.included) { emit('toast', '已排除的功能项无需确认', 'info'); return }
  const unique = new Map()
  for (const item of features.value.filter((row) => dirty.value.has(row.id))) unique.set(item.id, item)
  unique.set(feature.id, feature)
  await savePatches([...unique.values()], [feature.id], `已确认：${feature.countingItemName || feature.code}`)
}

async function confirmSelected() {
  const targets = features.value.filter((item) => selection.value.has(item.id) && item.included)
  if (!targets.length) { emit('toast', '请选择需要确认的纳入功能项', 'info'); return }
  const unique = new Map(features.value.filter((item) => dirty.value.has(item.id)).map((item) => [item.id, item]))
  for (const item of targets) unique.set(item.id, item)
  await savePatches([...unique.values()], targets.map((item) => item.id), `已批量确认 ${targets.length} 项`)
}

async function saveSelectedExcluded() {
  const targets = features.value.filter((item) => selection.value.has(item.id))
  if (!targets.length) return
  const updated = targets.map((item) => ({ ...item, included: false }))
  await savePatches(updated, [], `已排除 ${targets.length} 项`)
}

async function mergeSelected() {
  if (selection.value.size < 2) { emit('toast', '请至少选择两个疑似重复的功能项', 'info'); return }
  const rows = features.value.filter((item) => selection.value.has(item.id))
  const targetName = window.prompt('合并后的计数项名称', rows[0].countingItemName || '') ?? rows[0].countingItemName
  try {
    saving.value = true
    const response = await api(`/api/v1/projects/${props.project.project.id}/features/merge`, {
      method: 'POST', body: { featureIds: rows.map((item) => item.id), targetName, reason: editReason.value.trim() || '人工确认重复功能项并合并' },
    })
    resetFromResponse(response)
    emit('toast', `已合并 ${rows.length} 个功能项`, 'success')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { saving.value = false }
}

async function runAi() {
  if (!props.project) return
  if (dirty.value.size) await saveDirty()
  const ids = aiCandidateIds.value
  if (!ids.length) { emit('toast', '没有需要 AI 识别的未确认功能项', 'info'); return }
  aiRunning.value = true
  aiProgress.value = { done: 0, total: ids.length }
  let analyzed = 0, failed = 0, split = 0, splitInto = 0
  try {
    for (let start = 0; start < ids.length; start += 8) {
      const chunk = ids.slice(start, start + 8)
      const response = await api(`/api/v1/projects/${props.project.project.id}/ai/analyze`, { method: 'POST', body: { featureIds: chunk } })
      if (!response.enabled) { emit('toast', response.message || 'AI 智能识别未启用', 'error'); break }
      analyzed += response.analyzed || 0; failed += response.failed || 0
      split += response.split || 0; splitInto += response.splitInto || 0
      if (response.features) {
        features.value = response.features.map((item) => ({ ...item, analysis: { ...(item.analysis || {}) } }))
        if (!features.value.some((item) => item.id === selectedId.value)) selectedId.value = features.value[0]?.id || ''
      }
      aiProgress.value = { done: Math.min(start + chunk.length, ids.length), total: ids.length }
    }
    if (analyzed || failed) {
      const detail = await api(`/api/v1/projects/${props.project.project.id}`)
      emit('project-loaded', detail)
      const splitText = split ? `，其中 ${split} 条拆分为 ${splitInto} 个功能点` : ''
      const failedText = failed ? `，${failed} 条未成功` : ''
      emit('toast', `识别完成：处理 ${analyzed} 条${splitText}${failedText}`, analyzed ? 'success' : 'error')
    }
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { aiRunning.value = false }
}

function sourceLabel(feature) {
  const source = feature.analysis?.category_source
  return { IMPORTED: '原始工作簿', INFERRED: '规则推断', SPLIT_RULE: '明确拆分规则', SEMANTIC_ADVISOR: '语义拆分建议', AI_IDENTIFICATION: 'AI 智能识别', MANUAL: '人工修改', DEFAULTED: '系统默认值' }[source] || '系统分析'
}
function basisOf(feature) { return feature.basis || feature.analysis?.category_basis || '—' }
function evidenceOf(feature) { return feature.evidence || feature.analysis?.semantic_evidence || feature.analysis?.ai_evidence || '' }
function uncertaintyOf(feature) { return feature.uncertainty || feature.analysis?.ai_uncertainty || '' }
</script>

<template>
  <div v-if="!project" class="panel empty-block page-empty"><Sparkles :size="34" /><strong>请先选择或创建评估项目</strong><span>完成资料导入后，可在这里查看和整理功能清单。</span><button class="button primary" @click="emit('navigate', 'import')">前往资料导入</button></div>
  <div v-else-if="!features.length" class="panel empty-block page-empty"><Sparkles :size="34" /><strong>项目还没有功能清单</strong><span>先上传 Excel 或 Word 资料，确认表头、数据起始行和字段映射。</span><button class="button primary" @click="emit('navigate', 'import')">导入资料</button></div>
  <div v-else class="workbench-view">
    <div class="section-toolbar">
      <div><h2>{{ mode === 'identify' ? '智能功能识别' : '评估审核' }}</h2><p>{{ project.project.name }} · 功能分类、拆分与审核</p></div>
      <div class="toolbar-actions">
        <button class="button secondary" :disabled="saving || !dirty.size" @click="saveDirty"><Save :size="15" />保存修改<span v-if="dirty.size">（{{ dirty.size }}）</span></button>
        <button class="button secondary" @click="emit('navigate', 'cost')">下一步：费用测算<ArrowRight :size="14" /></button>
        <button class="button primary" :disabled="aiRunning || !aiCandidateIds.length" @click="runAi"><LoaderCircle v-if="aiRunning" class="spin" :size="15" /><WandSparkles v-else :size="15" />{{ aiRunning ? `AI 识别中 ${aiProgress.done}/${aiProgress.total}` : selection.size ? `AI 识别所选（${aiCandidateIds.length}）` : 'AI 智能识别' }}</button>
      </div>
    </div>

    <div class="stat-strip">
      <button v-for="[key, label] in filterOptions" :key="key" class="stat-chip" :class="{ active: filter === key }" @click="changeFilter(key)"><span>{{ label }}</span><strong>{{ key === 'all' ? counts.total : counts[key] }}</strong></button>
      <div class="stat-strip-note">共 {{ counts.total }} 项 · 已确认 {{ counts.confirmed }} · 不计入 {{ counts.excluded }}</div>
    </div>

    <div class="workbench-grid">
      <section class="panel feature-list-panel">
        <div class="list-toolbar">
          <div class="search-box"><Search :size="15" /><input v-model="search" placeholder="搜索编号、模块、计数项或功能描述" /></div>
          <span class="result-count">显示 {{ filtered.length }} / {{ features.length }} 项</span>
        </div>
        <div v-if="selectedCount" class="batch-bar">
          <div><Filter :size="14" /><strong>已选 {{ selectedCount }} 项</strong></div>
          <button class="button primary small" :disabled="saving" @click="confirmSelected"><Check :size="13" />确认纳入项</button>
          <button class="button secondary small" :disabled="saving" @click="saveSelectedExcluded">批量排除</button>
          <button class="button secondary small" :disabled="saving || selectedCount < 2" @click="mergeSelected"><GitMerge :size="13" />合并重复项</button>
          <button class="text-link" @click="selection = new Set()">取消选择</button>
        </div>
        <div class="feature-table-wrap"><table class="feature-table">
          <thead><tr><th class="check-col"><input type="checkbox" :checked="filtered.length && filtered.every((item) => selection.has(item.id))" @change="toggleAllVisible" /></th><th>编号</th><th>计数项名称 / 来源</th><th>归属层级</th><th>建议类型</th></tr></thead>
          <tbody>
            <tr v-for="feature in filtered" :key="feature.id" :class="{ selected: selectedId === feature.id, excluded: !feature.included, dirty: dirty.has(feature.id) }" @click="chooseFeature(feature.id)">
              <td class="check-col"><input type="checkbox" :aria-label="`选择 ${feature.countingItemName || feature.code}`" :checked="selection.has(feature.id)" @click.stop @change="toggleChecked(feature.id)" /></td>
              <td><span class="feature-code">{{ feature.fpaId || feature.code }}</span><small class="table-sub">{{ feature.code }}<template v-if="feature.sourceRow"> · 行 {{ feature.sourceRow }}</template></small></td>
              <td><strong class="feature-name">{{ feature.countingItemName || '未命名计数项' }}</strong><span class="feature-desc">{{ feature.originalDescription || '缺少功能描述' }}</span><small class="source-label">{{ feature.sourceFile || '未记录来源' }} · {{ feature.sourceLocation || '—' }}</small></td>
              <td class="feature-hierarchy"><span class="hierarchy-text">{{ feature.systemName || '未填系统' }}<b>/</b>{{ feature.subsystemName || '未填子系统' }}</span><small class="table-sub">{{ feature.moduleLevel2 || feature.moduleLevel1 || '未填功能模块' }}</small></td>
              <td><span class="category-pill" :class="feature.functionCategory || 'none'">{{ feature.functionCategory || '待定' }}</span><small class="table-sub">{{ categoryLabel(feature.functionCategory) }}</small><small v-if="dirty.has(feature.id)" class="dirty-label">未保存</small></td>
            </tr>
            <tr v-if="!filtered.length"><td colspan="5" class="empty-state">当前筛选条件下没有功能项。</td></tr>
          </tbody>
        </table></div>
      </section>

      <aside v-if="selectedFeature" class="panel detail-panel">
        <div class="detail-head">
          <div><span class="feature-code">{{ selectedFeature.fpaId || selectedFeature.code }}</span><h3>{{ selectedFeature.countingItemName || '未命名计数项' }}</h3></div>
        </div>
        <div class="source-location"><span>{{ selectedFeature.sourceFile || '未记录来源' }}</span><b>·</b><span>{{ selectedFeature.sourceLocation || '—' }}</span></div>

        <section class="detail-section">
          <div class="detail-section-title"><span>原始功能描述</span></div>
          <textarea v-model="selectedFeature.originalDescription" class="detail-textarea" rows="4" @input="markDirty(selectedFeature.id)"></textarea>
        </section>

        <section class="detail-section ai-section">
          <div class="detail-section-title"><span>业务理解与识别依据</span><span class="source-tag"><Sparkles :size="11" />{{ sourceLabel(selectedFeature) }}</span></div>
          <dl class="detail-dl">
            <template v-if="selectedFeature.businessMeaning"><dt>业务理解</dt><dd>{{ selectedFeature.businessMeaning }}</dd></template>
            <dt>识别依据</dt><dd>{{ basisOf(selectedFeature) }}</dd>
            <dt>原文证据</dt><dd><q v-if="evidenceOf(selectedFeature)">{{ evidenceOf(selectedFeature) }}</q><span v-else>—</span></dd>
            <dt>不确定因素</dt><dd>{{ uncertaintyOf(selectedFeature) || '无额外不确定因素' }}</dd>
            <template v-if="selectedFeature.analysis?.split_from"><dt>拆分来源</dt><dd>{{ selectedFeature.analysis.split_from }}</dd></template>
          </dl>
        </section>

        <section class="detail-section">
          <div class="detail-section-title"><span>评估调整</span><label class="tiny-check"><input v-model="selectedFeature.included" type="checkbox" @change="markDirty(selectedFeature.id)" />计入估算</label></div>
          <div class="detail-form-grid">
            <label class="field span-2"><span>计数项名称</span><input v-model.trim="selectedFeature.countingItemName" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field"><span>推荐类别</span><select v-model="selectedFeature.functionCategory" @change="markDirty(selectedFeature.id)"><option value="">未定</option><option value="ILF">ILF · 内部逻辑文件</option><option value="EIF">EIF · 外部接口文件</option><option value="EI">EI · 外部输入</option><option value="EO">EO · 外部输出</option><option value="EQ">EQ · 外部查询</option></select></label>
            <label class="field"><span>修改类型</span><select v-model="selectedFeature.modificationType" @change="markDirty(selectedFeature.id)"><option value="NEW">新增</option><option value="MODIFIED">修改</option><option value="DELETED">删除</option></select></label>
            <label class="field"><span>复杂度</span><select v-model="selectedFeature.complexityLevel" @change="markDirty(selectedFeature.id)"><option value="LOW">低</option><option value="MEDIUM">中</option><option value="HIGH">高</option></select></label>
            <label class="field"><span>复用程度</span><select v-model="selectedFeature.reuseLevel" @change="markDirty(selectedFeature.id)"><option value="LOW">低</option><option value="MEDIUM">中</option><option value="HIGH">高</option></select></label>
            <label class="field span-2"><span>所属系统</span><input v-model.trim="selectedFeature.systemName" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>所属子系统</span><input v-model.trim="selectedFeature.subsystemName" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>一级功能模块</span><input v-model.trim="selectedFeature.moduleLevel1" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>二级功能模块</span><input v-model.trim="selectedFeature.moduleLevel2" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>三级功能模块</span><input v-model.trim="selectedFeature.moduleLevel3" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>四级功能模块</span><input v-model.trim="selectedFeature.moduleLevel4" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>备注</span><input v-model.trim="selectedFeature.remark" @input="markDirty(selectedFeature.id)" /></label>
            <label class="field span-2"><span>调整原因（写入追溯记录）</span><input v-model.trim="editReason" placeholder="例如：客户补充需求，确认按 EI 计量" /></label>
          </div>
          <div class="detail-actions">
            <button class="button secondary" :disabled="saving" @click="saveDirty"><Save :size="14" />保存修改</button>
            <button class="button primary" :disabled="saving || !selectedFeature.included" @click="confirmFeature(selectedFeature)"><Check :size="14" />确认建议</button>
          </div>
        </section>
        <div class="detail-audit-note"><RotateCcw :size="12" />修改前后值、人员、时间和原因将自动记录，可在系统设置或追溯接口中查询。</div>
      </aside>
    </div>
  </div>
</template>
