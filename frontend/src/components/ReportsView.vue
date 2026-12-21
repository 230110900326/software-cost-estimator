<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import {
  CheckCircle2, CircleAlert, Download, FileDown, FileText, LoaderCircle, RefreshCw,
} from 'lucide-vue-next'
import { api, downloadReport } from '../api.js'
import { formatDateTime, formatNumber } from '../format.js'

const props = defineProps({ project: Object, projects: { type: Array, default: () => [] }, templateNames: { type: Object, default: () => ({}) } })
const emit = defineEmits(['project-loaded', 'open-project', 'navigate', 'toast'])

const allReports = ref([])
const projectFilter = ref('')
const versionId = ref('')
const draft = ref(true)
const format = ref('xlsx')
const customName = ref('')
const generating = ref(false)
const loadingAll = ref(false)

const activeReports = computed(() => projectFilter.value && props.project?.project?.id === projectFilter.value
  ? (props.project.reports || []) : allReports.value)
const selectedVersion = computed(() => props.project?.versions?.find((item) => item.id === versionId.value) || null)

watch(() => props.project?.project?.id, (id) => {
  projectFilter.value = id || ''
  if (!id) { versionId.value = ''; draft.value = true; return }
  const versions = props.project?.versions || []
  versionId.value = versions[0]?.id || ''
  draft.value = !versions.length
}, { immediate: true })

watch(() => props.project?.versions?.length, () => {
  if (!props.project) return
  const versions = props.project.versions || []
  if (!versions.some((item) => item.id === versionId.value)) versionId.value = versions[0]?.id || ''
  if (!versions.length) draft.value = true
}, { immediate: true })

onMounted(loadAll)

async function loadAll() {
  loadingAll.value = true
  try { allReports.value = await api('/api/v1/reports') }
  catch (exception) { emit('toast', exception.message, 'error') }
  finally { loadingAll.value = false }
}

function changeVersion() {
  if (versionId.value) draft.value = false
  else draft.value = true
}

function changeProjectFilter() {
  if (projectFilter.value) emit('open-project', projectFilter.value)
  else { loadAll() }
}

async function generate() {
  if (!props.project) return
  if (!draft.value && !versionId.value) { emit('toast', '生成正式报告前请选择一个已保存的方案版本', 'error'); return }
  generating.value = true
  try {
    const report = await api(`/api/v1/projects/${props.project.project.id}/reports`, {
      method: 'POST', body: { versionId: versionId.value || null, format: format.value, draft: draft.value, fileName: customName.value.trim() },
    })
    const detail = await api(`/api/v1/projects/${props.project.project.id}`)
    emit('project-loaded', detail)
    await loadAll()
    emit('toast', `${report.fileName} 已生成`, 'success')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { generating.value = false }
}

async function download(report) {
  try { await downloadReport(report); emit('toast', `开始下载 ${report.fileName}`, 'success') }
  catch (exception) { emit('toast', exception.message, 'error') }
}
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar">
      <div><h2>报告中心</h2><p>正式报告来自已保存方案版本，计算数据保持一致；内部草稿会明确标记。</p></div>
      <select v-if="projects.length" v-model="projectFilter" class="toolbar-select" @change="changeProjectFilter"><option value="">查看全部报告</option><option v-for="item in projects" :key="item.id" :value="item.id">{{ item.name }}</option></select>
    </div>

    <section v-if="project && projectFilter === project.project.id" class="panel report-generator">
      <div class="panel-head"><div><h2>生成评估报告</h2><p>{{ project.project.name }} · 支持 Word、Excel、PDF</p></div><span class="badge neutral">标准快照 v1.0</span></div>
      <div class="report-form-grid">
        <label class="field"><span>数据来源版本</span><select v-model="versionId" @change="changeVersion"><option value="">当前项目数据（仅草稿可用）</option><option v-for="version in project.versions || []" :key="version.id" :value="version.id">{{ version.label }} · {{ version.scheme === 'basic' ? '基础方案' : version.scheme === 'full' ? '完整方案' : '标准方案' }} · {{ formatNumber(version.result?.costWan?.median, 4) }} 万元</option></select></label>
        <label class="field"><span>导出格式</span><select v-model="format"><option value="xlsx">Excel 工作簿 (.xlsx)</option><option value="docx">Word 报告 (.docx)</option><option value="pdf">PDF 报告 (.pdf)</option></select></label>
        <label class="field"><span>自定义文件名</span><input v-model.trim="customName" :placeholder="`${project.project.name}-造价评估`" /></label>
        <label class="toggle-card"><input v-model="draft" type="checkbox" /><div><strong>仅生成内部草稿</strong><span>允许在未确认时导出，但文件名和正文明确标记“内部草稿”</span></div></label>
      </div>
      <div class="report-generate-actions"><span v-if="selectedVersion" class="hint-text">报告数据来自 {{ selectedVersion.label }} 快照，金额与最终确认数据保持一致。</span><span v-else class="hint-text">未选择方案版本，只能生成内部草稿。</span><button class="button primary" :disabled="generating || (!draft && !selectedVersion)" @click="generate"><LoaderCircle v-if="generating" class="spin" :size="15" /><FileDown v-else :size="15" />{{ generating ? '正在生成报告…' : draft ? '生成内部草稿' : '生成正式报告' }}</button></div>
    </section>

    <section class="panel table-card">
      <div class="panel-head padded"><div><h2>{{ projectFilter ? '项目报告' : '全部报告' }}</h2><p>共 {{ activeReports.length }} 份报告</p></div><button class="text-link" :disabled="loadingAll" @click="loadAll"><RefreshCw :size="13" />刷新</button></div>
      <div class="table-wrap"><table class="reports-table">
        <thead><tr><th>文件名</th><th>项目</th><th>格式</th><th>性质</th><th>大小</th><th>生成时间</th><th></th></tr></thead>
        <tbody>
          <tr v-for="report in activeReports" :key="report.id">
            <td><div class="project-cell"><span class="project-icon"><FileText :size="16" /></span><div><strong>{{ report.fileName }}</strong><span>{{ report.templateName || templateNames[report.templateId] || report.templateId }}</span></div></div></td>
            <td>{{ report.projectName }}</td><td><span class="badge neutral">{{ report.format.toUpperCase() }}</span></td>
            <td><span class="badge" :class="report.draft ? 'warning' : 'success'">{{ report.draft ? '内部草稿' : '正式版' }}</span></td>
            <td>{{ formatNumber(report.sizeBytes / 1024, 1) }} KB</td><td>{{ formatDateTime(report.createdAt) }}</td>
            <td><button class="button secondary small" @click="download(report)"><Download :size="13" />下载</button></td>
          </tr>
          <tr v-if="!activeReports.length"><td colspan="7" class="empty-state">尚无报告记录。选择项目并生成第一份评估报告。</td></tr>
        </tbody>
      </table></div>
    </section>
  </div>
</template>
