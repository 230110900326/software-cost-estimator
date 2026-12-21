<script setup>
import { computed, onMounted, ref } from 'vue'
import { CircleAlert, CircleCheck, LoaderCircle } from 'lucide-vue-next'
import { api, staticPreview } from './api.js'
import SidebarNav from './components/SidebarNav.vue'
import WorkbenchView from './components/WorkbenchView.vue'
import ProjectsView from './components/ProjectsView.vue'
import ImportView from './components/ImportView.vue'
import ReviewWorkbench from './components/ReviewWorkbench.vue'
import CostView from './components/CostView.vue'
import BudgetView from './components/BudgetView.vue'
import TemplateSettingsView from './components/TemplateSettingsView.vue'
import ReportsView from './components/ReportsView.vue'
import HistoryView from './components/HistoryView.vue'
import ParametersView from './components/ParametersView.vue'
import AccessView from './components/AccessView.vue'
import SettingsView from './components/SettingsView.vue'
import ProjectEditDialog from './components/ProjectEditDialog.vue'

const view = ref('dashboard')
const projects = ref([])
const dashboard = ref(null)
const currentProject = ref(null)
const options = ref({ stageFactors: [], applicationFactors: [], languageFactors: [] })
const settings = ref(null)
const templates = ref({})
const templateNames = computed(() => Object.fromEntries(Object.entries(templates.value)
  .map(([id, preset]) => [id, preset.name])))
const systemInfo = ref(null)
const editingProject = ref(null)
const historyRefreshKey = ref(0)
const loading = ref(false)
const maxStep = ref(0)
const toast = ref({ message: '', type: 'success', visible: false })
let toastTimer

const pageMeta = {
  dashboard: ['工作空间', '工作台'], projects: ['工作空间', '项目管理'], history: ['工作空间', '评估历史'],
  budget: ['工作空间', '预算管理'], templates: ['系统管理', '评估模板设置'],
  import: ['评估流程', '资料导入'], identify: ['评估流程', '智能识别与审核'], review: ['评估流程', '智能识别与审核'],
  cost: ['评估流程', '费用测算'], reports: ['评估流程', '报告中心'], parameters: ['系统管理', '计价参数'],
  access: ['系统管理', '用户与权限'], settings: ['系统管理', '系统设置'],
}
const currentTitle = computed(() => pageMeta[view.value]?.[1] || '工作台')
const currentGroup = computed(() => pageMeta[view.value]?.[0] || '工作空间')
const currentProjectName = computed(() => currentProject.value?.project?.name || '')
const currentFlowStep = computed(() => {
  if (view.value === 'import') return 0
  if (view.value === 'identify' || view.value === 'review') return 1
  if (view.value === 'cost') return 2
  if (view.value === 'reports') return 3
  return -1
})

function flowIndex(target) {
  return { import: 0, identify: 1, review: 1, cost: 2, reports: 3 }[target] ?? -1
}

function reachedStep(detail) {
  if (!detail?.project) return 0
  const features = detail.features || []
  const included = features.filter((item) => item.included)
  let step = features.length ? 1 : 0
  if ((included.length && included.every((item) => item.identificationStatus === 'CONFIRMED'))
    || (detail.versions?.length || 0) > 0) step = Math.max(step, 2)
  if (detail.project.status === 'COMPLETED' || (detail.reports?.length || 0) > 0) step = Math.max(step, 3)
  return step
}

onMounted(async () => {
  if (staticPreview) return
  await Promise.allSettled([loadOptions(), loadSettings(), loadTemplates(), loadProjects(), loadDashboard(), loadSystemInfo()])
})

async function loadOptions() {
  try { options.value = await api('/api/v1/options') }
  catch (exception) { showToast(exception.message, 'error') }
}
async function loadSettings() {
  try { settings.value = await api('/api/v1/settings') }
  catch {}
}
async function loadTemplates() {
  try { templates.value = await api('/api/v1/settings/templates') }
  catch (exception) { showToast(exception.message, 'error') }
}
async function loadProjects() {
  try { projects.value = await api('/api/v1/projects') }
  catch (exception) { showToast(exception.message, 'error') }
}
async function loadDashboard() {
  try { dashboard.value = await api('/api/v1/dashboard') }
  catch (exception) { showToast(exception.message, 'error') }
}
async function loadSystemInfo() {
  try { systemInfo.value = await api('/api/v1/system-info') }
  catch {}
}
async function refreshLists() {
  await Promise.all([loadProjects(), loadDashboard(), loadSystemInfo(), loadSettings()])
}

async function onSettingsUpdated(updated) {
  if (updated) {
    options.value = { ...options.value, ...updated }
    settings.value = {
      ...(settings.value || {}),
      pricing: { ...(settings.value?.pricing || {}), ...updated },
    }
  }
  await Promise.allSettled([loadOptions(), loadSettings()])
}

function navigate(target) {
  if (target === 'review') target = 'identify'
  if (flowIndex(target) >= 0) maxStep.value = Math.max(maxStep.value, flowIndex(target))
  view.value = target
  if (target === 'dashboard') loadDashboard()
  if (target === 'projects') loadProjects()
}

async function openProject(id) {
  if (!id) return
  loading.value = true
  try {
    const detail = await api(`/api/v1/projects/${id}`)
    currentProject.value = detail
    maxStep.value = reachedStep(detail)
    if (!detail.features.length) view.value = 'import'
    else if (detail.project.status === 'COMPLETED') view.value = 'reports'
    else if (detail.project.status === 'READY') view.value = 'cost'
    else view.value = 'identify'
  } catch (exception) { showToast(exception.message, 'error') }
  finally { loading.value = false }
}

async function onProjectCreated(detail) {
  currentProject.value = detail
  maxStep.value = 0
  await Promise.all([loadProjects(), loadDashboard()])
}

async function onProjectLoaded(detail) {
  if (!detail?.project) return
  currentProject.value = detail
  maxStep.value = Math.max(maxStep.value, reachedStep(detail))
  const index = projects.value.findIndex((item) => item.id === detail.project.id)
  if (index >= 0) projects.value.splice(index, 1, detail.project)
  else projects.value.unshift(detail.project)
}

async function deleteProject(id) {
  try {
    await api(`/api/v1/projects/${id}`, { method: 'DELETE' })
    if (currentProject.value?.project?.id === id) currentProject.value = null
    historyRefreshKey.value++
    await refreshLists()
    showToast('项目已删除', 'success')
  } catch (exception) { showToast(exception.message, 'error') }
}

async function editProject(project) {
  if (!project?.id) return
  try {
    const detail = await api(`/api/v1/projects/${project.id}`)
    editingProject.value = detail.project
  } catch (exception) { showToast(exception.message, 'error') }
}

async function onProjectUpdated(detail) {
  editingProject.value = null
  onProjectLoaded(detail)
  historyRefreshKey.value++
  await refreshLists()
  showToast('项目资料已更新', 'success')
}

function newProject() {
  currentProject.value = null
  maxStep.value = 0
  view.value = 'import'
}

function showToast(message, type = 'success') {
  toast.value = { message, type, visible: true }
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { toast.value.visible = false }, 4200)
}
</script>

<template>
  <div class="app-shell">
    <SidebarNav :active="view" :project-name="currentProjectName" :static-preview="staticPreview" :current-step="currentFlowStep" :max-step="maxStep" @navigate="navigate" />
    <main class="main-area">
      <header class="topbar">
        <div class="breadcrumb"><span>{{ currentGroup }}</span><b>/</b><strong>{{ currentTitle }}</strong><span v-if="currentProjectName" class="top-project-name">· {{ currentProjectName }}</span></div>
        <div class="topbar-meta">
          <select v-if="projects.length && !staticPreview" class="top-project-switch" :value="currentProject?.project?.id || ''" @change="$event.target.value && openProject($event.target.value)">
            <option value="">切换评估项目…</option><option v-for="project in projects" :key="project.id" :value="project.id">{{ project.name }}</option>
          </select>
          <span class="status-dot" :class="{ preview: staticPreview }"></span>{{ staticPreview ? '静态界面预览' : '服务已连接' }}<span></span>IFPUG 功能点法
        </div>
      </header>
      <div v-if="loading" class="loading-bar"><LoaderCircle class="spin" :size="15" />正在加载项目数据…</div>
      <div class="workspace">
        <div v-if="staticPreview" class="preview-state"><CircleAlert :size="18" /><div><strong>当前是静态界面预览</strong><span>页面未连接后端，项目存储、功能识别和报告导出暂不可用。</span></div></div>

        <WorkbenchView v-if="view === 'dashboard'" :dashboard="dashboard" :static-preview="staticPreview" @navigate="navigate" @open-project="openProject" />
        <ProjectsView v-else-if="view === 'projects'" :projects="projects" :current-project-id="currentProject?.project?.id" @open-project="openProject" @new-project="newProject" @edit-project="editProject" @delete-project="deleteProject" />
        <ImportView v-else-if="view === 'import'" :project="currentProject" :projects="projects" :template-names="templateNames" :default-template="settings?.pricing?.defaultTemplate || 'standard'" :static-preview="staticPreview" @project-created="onProjectCreated" @project-loaded="onProjectLoaded" @open-project="openProject" @navigate="navigate" @toast="showToast" />
        <ReviewWorkbench v-else-if="view === 'identify' || view === 'review'" :project="currentProject" mode="identify" @project-loaded="onProjectLoaded" @navigate="navigate" @toast="showToast" />
        <CostView v-else-if="view === 'cost'" :project="currentProject" :options="options" :projects="projects" :template-names="templateNames" :templates="templates" @project-loaded="onProjectLoaded" @open-project="openProject" @navigate="navigate" @toast="showToast" />
        <BudgetView v-else-if="view === 'budget'" :project="currentProject" :projects="projects" :static-preview="staticPreview" @navigate="navigate" @toast="showToast" />
        <TemplateSettingsView v-else-if="view === 'templates'" :options="options" :static-preview="staticPreview" @toast="showToast" @templates-updated="loadTemplates" />
        <ReportsView v-else-if="view === 'reports'" :project="currentProject" :projects="projects" :template-names="templateNames" @project-loaded="onProjectLoaded" @open-project="openProject" @navigate="navigate" @toast="showToast" />
        <HistoryView v-else-if="view === 'history'" :projects="projects" :refresh-key="historyRefreshKey" @open-project="openProject" @new-project="newProject" @edit-project="editProject" @delete-project="deleteProject" @toast="showToast" />
        <ParametersView v-else-if="view === 'parameters'" :options="options" :settings="settings" :static-preview="staticPreview" @settings-updated="onSettingsUpdated" @toast="showToast" />
        <AccessView v-else-if="view === 'access'" />
        <SettingsView v-else-if="view === 'settings'" :info="systemInfo" :options="options" :settings="settings" :template-names="templateNames" :static-preview="staticPreview" @settings-updated="onSettingsUpdated" @toast="showToast" />
      </div>
    </main>
    <transition name="toast">
      <div v-if="toast.visible" class="toast-message" :class="toast.type" role="status"><CircleCheck v-if="toast.type === 'success'" :size="17" /><CircleAlert v-else :size="17" /><span>{{ toast.message }}</span></div>
    </transition>
    <ProjectEditDialog v-if="editingProject" :project="editingProject" :template-names="templateNames" @close="editingProject = null" @saved="onProjectUpdated" />
  </div>
</template>
