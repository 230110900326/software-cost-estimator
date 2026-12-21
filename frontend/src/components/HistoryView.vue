<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { ArrowRight, GitCompareArrows, LoaderCircle, Pencil, Plus, RefreshCw, Trash2 } from 'lucide-vue-next'
import { api } from '../api.js'
import { formatDateTime, formatNumber } from '../format.js'

const props = defineProps({ projects: { type: Array, default: () => [] }, refreshKey: { type: Number, default: 0 } })
const emit = defineEmits(['open-project', 'new-project', 'edit-project', 'delete-project', 'toast'])
const versions = ref([])
const loading = ref(false)
const compareProjectId = ref('')
const fromId = ref('')
const toId = ref('')
const comparing = ref(false)
const comparison = ref(null)

const versionProjects = computed(() => {
  const map = new Map()
  for (const version of versions.value) map.set(version.projectId, { id: version.projectId, name: version.projectName, count: (map.get(version.projectId)?.count || 0) + 1 })
  return [...map.values()]
})
const projectVersions = computed(() => versions.value.filter((item) => item.projectId === compareProjectId.value).sort((a, b) => b.versionNumber - a.versionNumber))

watch(compareProjectId, () => {
  const rows = projectVersions.value
  toId.value = rows[0]?.id || ''
  fromId.value = rows[1]?.id || rows[0]?.id || ''
  comparison.value = null
})

watch(() => props.refreshKey, load)

onMounted(load)

async function load() {
  loading.value = true
  try {
    versions.value = await api('/api/v1/history')
    if (!versionProjects.value.some((item) => item.id === compareProjectId.value)) {
      compareProjectId.value = versionProjects.value.find((item) => item.count >= 2)?.id || versionProjects.value[0]?.id || ''
    }
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { loading.value = false }
}

async function compare() {
  if (!compareProjectId.value || !fromId.value || !toId.value) return
  if (fromId.value === toId.value) { emit('toast', '请选择两个不同版本进行对比', 'info'); return }
  comparing.value = true
  try { comparison.value = await api(`/api/v1/projects/${compareProjectId.value}/versions/compare?from=${encodeURIComponent(fromId.value)}&to=${encodeURIComponent(toId.value)}`) }
  catch (exception) { emit('toast', exception.message, 'error') }
  finally { comparing.value = false }
}

function schemeLabel(value) { return value === 'basic' ? '基础方案' : value === 'full' ? '完整方案' : '标准方案' }

function editProject(version) {
  emit('edit-project', props.projects.find((item) => item.id === version.projectId) || { id: version.projectId, name: version.projectName })
}

function removeProject(version) {
  if (window.confirm(`确定删除项目“${version.projectName}”吗？该项目全部功能项、版本记录和报告将一并删除，且无法恢复。`)) {
    emit('delete-project', version.projectId)
  }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar"><div><h2>评估历史</h2><p>查看所有项目的版本快照与功能范围、参数和金额差异。</p></div><div class="toolbar-actions"><button class="button secondary" :disabled="loading" @click="load"><RefreshCw :size="14" />刷新历史</button><button class="button primary" @click="emit('new-project')"><Plus :size="15" />新建项目</button></div></div>

    <section class="panel compare-panel">
      <div class="panel-head"><div><h2>版本差异对比</h2><p>对比同一项目两个版本的功能清单和测算结果变化</p></div><GitCompareArrows :size="20" /></div>
      <div v-if="!versionProjects.length" class="empty-inline">保存至少一个方案版本后可在此对比。</div>
      <template v-else>
        <div class="compare-controls">
          <label class="field"><span>项目</span><select v-model="compareProjectId"><option v-for="item in versionProjects" :key="item.id" :value="item.id">{{ item.name }}（{{ item.count }} 个版本）</option></select></label>
          <label class="field"><span>基准版本</span><select v-model="fromId"><option v-for="item in projectVersions" :key="item.id" :value="item.id">{{ item.label }} · {{ formatDateTime(item.createdAt) }}</option></select></label>
          <label class="field"><span>对比版本</span><select v-model="toId"><option v-for="item in projectVersions" :key="item.id" :value="item.id">{{ item.label }} · {{ formatDateTime(item.createdAt) }}</option></select></label>
          <button class="button primary" :disabled="comparing || !fromId || !toId" @click="compare"><LoaderCircle v-if="comparing" class="spin" :size="14" /><GitCompareArrows v-else :size="14" />开始对比</button>
        </div>
        <div v-if="comparison" class="compare-result">
          <div class="compare-metrics"><div><span>新增功能项</span><strong>{{ comparison.added?.length || 0 }}</strong></div><div><span>移除功能项</span><strong>{{ comparison.removed?.length || 0 }}</strong></div><div><span>字段变化</span><strong>{{ comparison.changed?.length || 0 }}</strong></div><div><span>UFP 变化</span><strong>{{ formatNumber(comparison.ufpDelta, 2) }}</strong></div><div><span>中位费用变化（万元）</span><strong>{{ formatNumber(comparison.costMedianDelta, 4) }}</strong></div></div>
          <div v-if="comparison.changed?.length" class="diff-list"><div v-for="item in comparison.changed.slice(0, 10)" :key="item.id"><strong>{{ item.code }} · {{ item.name }}</strong><span>{{ Object.keys(item.after).map((key) => `${key}: ${item.before[key] ?? '—'} → ${item.after[key] ?? '—'}`).join('；') }}</span></div></div>
        </div>
      </template>
    </section>

    <section class="panel table-card">
      <div class="panel-head padded"><div><h2>版本记录</h2><p>共 {{ versions.length }} 个版本</p></div></div>
      <div class="table-wrap"><table class="history-table">
        <thead><tr><th>版本</th><th>项目</th><th>方案</th><th>功能数</th><th>中位费用（万元）</th><th>版本说明</th><th>创建时间</th><th></th></tr></thead>
        <tbody>
          <tr v-for="version in versions" :key="version.id">
            <td><span class="version-tag">{{ version.label }}</span></td><td><strong>{{ version.projectName }}</strong></td><td>{{ schemeLabel(version.scheme) }}</td>
            <td>{{ version.features?.filter((item) => item.included).length || 0 }} 项</td><td>{{ formatNumber(version.result?.costWan?.median, 4) }}</td><td>{{ version.note || '—' }}</td><td>{{ formatDateTime(version.createdAt) }}</td>
            <td><div class="row-actions"><button class="button secondary small" @click="emit('open-project', version.projectId)">打开<ArrowRight :size="13" /></button><button class="icon-button" title="编辑项目" @click="editProject(version)"><Pencil :size="14" /></button><button class="icon-button danger" title="删除项目" @click="removeProject(version)"><Trash2 :size="14" /></button></div></td>
          </tr>
          <tr v-if="!versions.length"><td colspan="8" class="empty-state">{{ loading ? '正在读取历史…' : '尚无版本记录。' }}</td></tr>
        </tbody>
      </table></div>
    </section>
  </div>
</template>
