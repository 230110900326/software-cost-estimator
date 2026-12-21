<script setup>
import { computed, ref } from 'vue'
import { FolderKanban, Plus, Search, Trash2, ArrowRight, Layers3, Pencil } from 'lucide-vue-next'
import { formatDateTime, formatNumber, projectStatusClass, projectStatusLabel } from '../format.js'

const props = defineProps({ projects: { type: Array, default: () => [] }, loading: Boolean, currentProjectId: String })
const emit = defineEmits(['open-project', 'new-project', 'edit-project', 'delete-project'])
const query = ref('')
const statusFilter = ref('all')
const filtered = computed(() => props.projects.filter((project) => {
  const matchesSearch = !query.value.trim() || [project.name, project.description, project.id].some((value) => String(value || '').toLowerCase().includes(query.value.trim().toLowerCase()))
  const matchesStatus = statusFilter.value === 'all' || project.status === statusFilter.value
  return matchesSearch && matchesStatus
}))

function remove(project) {
  if (window.confirm(`确定删除项目“${project.name}”吗？项目功能项、版本记录和报告将一并删除。`)) emit('delete-project', project.id)
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar">
      <div><h2>项目管理</h2><p>统一管理评估项目、导入资料、人工复核进度和报告成果。</p></div>
      <button class="button primary" @click="emit('new-project')"><Plus :size="15" />新建项目</button>
    </div>
    <div class="panel table-card">
      <div class="table-toolbar">
        <div class="search-box"><Search :size="15" /><input v-model="query" placeholder="搜索项目名称或说明" /></div>
        <select v-model="statusFilter" class="toolbar-select"><option value="all">全部状态</option><option value="DRAFT">待导入</option><option value="IN_REVIEW">评估审核中</option><option value="READY">待保存方案</option><option value="COMPLETED">已完成</option><option value="ARCHIVED">已归档</option></select>
      </div>
      <div class="table-wrap"><table class="projects-table">
        <thead><tr><th>项目</th><th>状态</th><th>功能项</th><th>确认进度</th><th>中位费用（万元）</th><th>版本</th><th>最近更新</th><th></th></tr></thead>
        <tbody>
          <tr v-for="project in filtered" :key="project.id" :class="{ 'current-row': project.id === currentProjectId }">
            <td><div class="project-cell"><span class="project-icon"><FolderKanban :size="17" /></span><div><strong>{{ project.name }}</strong><span>{{ project.description || '暂无项目说明' }}</span></div></div></td>
            <td><span class="badge" :class="projectStatusClass(project.status)">{{ projectStatusLabel(project.status) }}</span></td>
            <td><strong class="number-strong">{{ project.featureCount }}</strong><small class="table-sub">{{ project.includedCount }} 项计入</small></td>
            <td><div class="table-progress"><div class="progress-track"><span :style="{ width: `${project.completionRate || 0}%` }"></span></div><small>{{ Math.round(project.completionRate || 0) }}%</small></div><small class="table-sub">{{ project.confirmedCount }} 已确认 / {{ project.pendingCount }} 待确认</small></td>
            <td>{{ project.costWanMedian == null ? '—' : formatNumber(project.costWanMedian, 4) }}</td>
            <td><span class="inline-icon"><Layers3 :size="13" />{{ project.versionCount }}</span></td>
            <td>{{ formatDateTime(project.updatedAt) }}</td>
            <td><div class="row-actions"><button class="button secondary small" @click="emit('open-project', project.id)">打开<ArrowRight :size="13" /></button><button class="icon-button" title="编辑项目" @click="emit('edit-project', project)"><Pencil :size="14" /></button><button class="icon-button danger" title="删除项目" @click="remove(project)"><Trash2 :size="14" /></button></div></td>
          </tr>
          <tr v-if="!filtered.length"><td colspan="8" class="empty-state">{{ projects.length ? '没有符合筛选条件的项目。' : '尚未创建项目，点击右上角“新建项目”开始。' }}</td></tr>
        </tbody>
      </table></div>
    </div>
  </div>
</template>
