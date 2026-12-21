<script setup>
import { computed, ref, watch } from 'vue'
import {
  ArrowRight, Check, CheckCircle2, CircleAlert, Database, FileSpreadsheet, FileText,
  FolderPlus, LoaderCircle, RefreshCw, Trash2, Upload, X,
} from 'lucide-vue-next'
import { api, uploadAndInspect } from '../api.js'

const props = defineProps({ project: Object, projects: { type: Array, default: () => [] }, templateNames: { type: Object, default: () => ({}) }, defaultTemplate: { type: String, default: 'standard' }, busy: Boolean, staticPreview: Boolean })
const emit = defineEmits(['project-loaded', 'project-created', 'open-project', 'navigate', 'toast'])

const newProject = ref({ name: '', description: '', templateId: props.defaultTemplate })
const creating = ref(false)
const inspected = ref(null)
const selectedSheetName = ref('')
const headerRow = ref(1)
const dataStartRow = ref(2)
const mapping = ref({})
const selectedTemplate = ref('standard')
const dragging = ref(false)
const extracting = ref(false)
const uploadQueue = ref([])
const fileInput = ref(null)

const mappingFields = [
  ['system_name', '系统'], ['subsystem_name', '子系统'], ['module_level_1', '一级功能模块'],
  ['module_level_2', '二级功能模块'], ['module_level_3', '三级功能模块'], ['module_level_4', '四级功能模块'],
  ['original_description', '功能描述'], ['counting_item_name', '计数项名称'], ['function_category', '功能类别'],
  ['complexity_level', '复杂度'], ['reuse_level', '复用度'], ['remark', '备注'], ['modification_type', '修改类型'],
]

const sheet = computed(() => inspected.value?.sheets?.find((item) => item.sheetName === selectedSheetName.value) ?? null)
const mappedCount = computed(() => Object.values(mapping.value).filter((column) => column !== '' && column !== null && column !== undefined).length)
const projectId = computed(() => props.project?.project?.id || '')
const files = computed(() => props.project?.files || [])

watch(() => props.defaultTemplate, (value) => {
  if (!props.project && !newProject.value.name && !newProject.value.description) newProject.value.templateId = value
})

watch(() => projectId.value, async (id) => {
  inspected.value = null
  uploadQueue.value = []
  if (!id) return
  if (props.project?.files?.length) {
    await inspectFile(props.project.files[0])
  }
}, { immediate: true })

watch(selectedSheetName, () => {
  if (!sheet.value) return
  selectedTemplate.value = sheet.value.templateId || 'standard'
  headerRow.value = sheet.value.detectedHeaderRow || 1
  dataStartRow.value = sheet.value.detectedDataStartRow || (headerRow.value + 1)
  mapping.value = { ...(sheet.value.suggestedMapping || {}) }
})

function resetProjectForm() {
  newProject.value = { name: '', description: '', templateId: props.defaultTemplate }
}

async function createProject() {
  if (!newProject.value.name.trim()) { emit('toast', '请填写项目名称', 'error'); return }
  creating.value = true
  try {
    const detail = await api('/api/v1/projects', { method: 'POST', body: newProject.value })
    emit('project-created', detail)
    emit('toast', '项目已创建，请上传 Excel 或 Word 资料', 'success')
    resetProjectForm()
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { creating.value = false }
}

function chooseExisting(event) {
  if (event.target.value) emit('open-project', event.target.value)
}

async function inspectFile(fileRecord) {
  if (!projectId.value || !fileRecord?.id) return
  try {
    const data = await api(`/api/v1/projects/${projectId.value}/files/${fileRecord.id}/inspect`)
    setInspection(data)
  } catch (exception) { emit('toast', exception.message, 'error') }
}

function setInspection(data) {
  inspected.value = data
  const sheets = data.sheets || []
  const best = sheets.find((item) => Object.keys(item.suggestedMapping || {}).length > 1) || sheets[0]
  selectedSheetName.value = best?.sheetName || ''
}

async function handleFiles(fileList) {
  const selected = Array.from(fileList || [])
  if (!selected.length) return
  if (!projectId.value) { emit('toast', '请先创建或选择评估项目', 'error'); return }
  for (const file of selected) {
    const item = { key: `${file.name}-${Date.now()}-${Math.random()}`, name: file.name, progress: 0, status: 'uploading', error: '' }
    uploadQueue.value = [...uploadQueue.value, item]
    try {
      const preview = await uploadAndInspect(file, (progress) => { item.progress = progress; uploadQueue.value = [...uploadQueue.value] })
      const detail = await api(`/api/v1/projects/${projectId.value}/files`, { method: 'POST', body: { uploadId: preview.uploadId, originalName: file.name } })
      item.status = 'done'; item.progress = 100
      uploadQueue.value = [...uploadQueue.value]
      emit('project-loaded', detail)
      setInspection(preview)
      emit('toast', `${file.name} 解析完成，请确认字段映射`, 'success')
    } catch (exception) {
      item.status = 'error'; item.error = exception.message
      uploadQueue.value = [...uploadQueue.value]
      emit('toast', `${file.name}：${exception.message}`, 'error')
    }
  }
  if (fileInput.value) fileInput.value.value = ''
}

function handleDrop(event) {
  dragging.value = false
  handleFiles(event.dataTransfer?.files)
}

async function removeSavedFile(fileRecord) {
  if (!window.confirm(`确定移除文件“${fileRecord.originalName}”吗？`)) return
  try {
    const detail = await api(`/api/v1/projects/${projectId.value}/files/${fileRecord.id}`, { method: 'DELETE' })
    emit('project-loaded', detail)
    emit('toast', '文件已移除', 'success')
    if (inspected.value?.uploadId === fileRecord.uploadId) {
      inspected.value = null
      if (detail.files?.length) await inspectFile(detail.files[0])
    }
  } catch (exception) { emit('toast', exception.message, 'error') }
}

async function extractRows() {
  if (!sheet.value || !inspected.value?.uploadId) return
  if (Number(dataStartRow.value) <= Number(headerRow.value)) {
    emit('toast', '数据起始行必须大于表头行', 'error'); return
  }
  extracting.value = true
  const mappedColumns = Object.fromEntries(Object.entries(mapping.value)
    .filter(([, column]) => column !== '' && column !== null && column !== undefined)
    .map(([field, column]) => [field, Number(column)]))
  try {
    const response = await api(`/api/v1/projects/${projectId.value}/imports/${inspected.value.uploadId}/extract`, {
      method: 'POST', body: {
        sheetName: selectedSheetName.value, headerRow: Number(headerRow.value),
        dataStartRow: Number(dataStartRow.value), mapping: mappedColumns,
      },
    })
    emit('project-loaded', response.project)
    emit('toast', `已读取并整理 ${response.count} 条功能项`, 'success')
    emit('navigate', 'identify')
  } catch (exception) { emit('toast', exception.message, 'error') }
  finally { extracting.value = false }
}
</script>

<template>
  <div class="view-stack">
    <section v-if="!project" class="panel import-start-panel">
      <div class="import-intro">
        <span class="eyebrow">项目创建与资料导入</span>
        <h2>先创建评估项目</h2>
        <p>项目用于保存原始文件、结构化功能清单、人工确认记录、方案版本和正式报告。</p>
      </div>
      <div class="create-project-grid">
        <label class="field span-2"><span>项目名称 *</span><input v-model.trim="newProject.name" placeholder="例如：抚州市新房购置一件事项目" @keyup.enter="createProject" /></label>
        <label class="field"><span>评估模板</span><select v-model="newProject.templateId"><option v-for="(name, id) in templateNames" :key="id" :value="id">{{ name }}</option></select></label>
        <label class="field span-3"><span>项目说明</span><textarea v-model.trim="newProject.description" rows="2" placeholder="评估范围、建设背景或客户补充说明"></textarea></label>
        <div class="form-actions span-3"><button class="button primary" :disabled="creating || staticPreview" @click="createProject"><LoaderCircle v-if="creating" class="spin" :size="15" /><FolderPlus v-else :size="15" />创建项目并继续</button></div>
      </div>
      <div v-if="projects.length" class="existing-project-picker">
        <span>或打开已有项目</span>
        <select @change="chooseExisting"><option value="">选择项目…</option><option v-for="item in projects" :key="item.id" :value="item.id">{{ item.name }} · {{ item.featureCount }} 项功能</option></select>
      </div>
    </section>

    <template v-else>
      <div class="project-context-bar panel">
        <div><span class="project-context-icon"><Database :size="17" /></span><div><strong>{{ project.project.name }}</strong><span>{{ project.project.description || '暂无项目说明' }} · {{ project.project.templateName || templateNames[project.project.templateId] }}</span></div></div>
        <div class="context-actions"><select :value="project.project.id" @change="chooseExisting"><option v-for="item in projects" :key="item.id" :value="item.id">{{ item.name }}</option></select><button class="button secondary small" @click="emit('navigate', 'projects')">项目列表</button></div>
      </div>

      <section class="import-upload-grid">
        <div class="panel upload-card">
          <div class="panel-head"><div><h2>上传原始资料</h2><p>支持拖拽和批量上传，文件将保存到项目空间。</p></div><span class="badge primary">第一步</span></div>
          <input ref="fileInput" class="visually-hidden" type="file" accept=".xlsx,.xlsm,.docx" multiple @change="handleFiles($event.target.files)" />
          <button class="dropzone" :class="{ dragging }" :disabled="staticPreview" @click="fileInput?.click()" @dragenter.prevent="dragging = true" @dragover.prevent="dragging = true" @dragleave.prevent="dragging = false" @drop.prevent="handleDrop">
            <span class="upload-icon"><Upload :size="22" /></span>
            <div><strong>点击选择或拖拽 Excel / Word 文件到此处</strong><span>支持 .xlsx、.xlsm、.docx，单个文件不超过 20 MB，可一次选择多个文件</span></div>
            <span class="button secondary small">选择文件</span>
          </button>
        </div>

        <div class="panel project-files-panel">
          <div class="panel-head"><div><h2>项目文件</h2><p>查看上传进度、解析状态，或点击文件重新确认解析结果。</p></div><span class="badge neutral">{{ files.length }} 个文件</span></div>
          <div class="project-files-body">
            <div v-if="uploadQueue.length" class="upload-queue">
              <div v-for="item in uploadQueue" :key="item.key" class="queue-row">
                <FileText :size="16" /><div class="queue-main"><strong>{{ item.name }}</strong><div class="progress-track"><span :class="{ error: item.status === 'error' }" :style="{ width: `${item.progress}%` }"></span></div><small v-if="item.error">{{ item.error }}</small></div>
                <LoaderCircle v-if="item.status === 'uploading'" class="spin" :size="15" /><CheckCircle2 v-else-if="item.status === 'done'" class="success-text" :size="15" /><CircleAlert v-else class="danger-text" :size="15" />
              </div>
            </div>

            <div v-if="files.length" class="saved-files">
              <div class="mini-heading">已上传文件 <small>点击文件可重新查看解析结果</small></div>
              <div v-for="file in files" :key="file.id" class="file-row" :class="{ active: inspected?.uploadId === file.uploadId }">
                <button class="file-main" @click="inspectFile(file)">
                  <span class="file-type">{{ file.sourceType }}</span>
                  <div><strong>{{ file.originalName }}</strong><span>{{ (file.sizeBytes / 1024 / 1024).toFixed(2) }} MB · {{ file.status === 'PARSED' ? '已解析' : file.status }}</span></div>
                </button>
                <button class="icon-button danger" title="移除文件" @click="removeSavedFile(file)"><Trash2 :size="14" /></button>
              </div>
            </div>
            <div v-if="!uploadQueue.length && !files.length" class="files-empty"><FileText :size="24" /><strong>还没有项目文件</strong><span>选择左侧区域上传 Excel 或 Word 资料，上传后会在这里显示解析状态。</span></div>
          </div>
        </div>
      </section>

      <section class="panel import-guide-strip">
        <div class="guide-strip-head"><span class="eyebrow">导入说明</span><h3>让原始数据可追溯</h3></div>
        <ul class="guide-list horizontal">
            <li><span>01</span><div><strong>保留原始文件</strong><small>记录文件名、格式、大小和上传时间</small></div></li>
            <li><span>02</span><div><strong>定位工作表与表头</strong><small>系统自动识别工作表、表头行和数据起始行</small></div></li>
            <li><span>03</span><div><strong>映射业务字段</strong><small>源报价、总价只作原始信息，不直接作为评估结果</small></div></li>
            <li><span>04</span><div><strong>生成功能清单</strong><small>自动继承层级、排除非功能项，并保留来源位置</small></div></li>
        </ul>
      </section>

      <template v-if="inspected && sheet">
        <section class="panel mapping-panel separate-mapping-panel">
          <div class="panel-title">
            <div><h2>字段映射</h2><p>根据表头自动匹配业务字段，可逐项修改对应列。</p></div>
            <span class="badge primary">{{ mappedCount }} / 13 已完成</span>
          </div>
          <div class="mapping-list">
            <label v-for="([field, label], index) in mappingFields" :key="field" class="mapping-row" :class="{ recognized: mapping[field] }">
              <span class="mapping-field"><small>{{ String(index + 1).padStart(2, '0') }}</small>{{ label }}</span>
              <select v-model.number="mapping[field]"><option :value="null">不映射此字段</option><option v-for="(header, columnIndex) in sheet.headers || []" :key="columnIndex" :value="columnIndex + 1">{{ String.fromCharCode(65 + (columnIndex % 26)) }} · {{ header || `第 ${columnIndex + 1} 列` }}</option></select>
              <span v-if="mapping[field]" class="mapped-check"><Check :size="12" />已匹配</span><span v-else class="mapped-empty">未映射</span>
            </label>
          </div>
          <div class="panel-actions">
            <button class="button secondary" :disabled="extracting" @click="emit('navigate', 'projects')">返回项目列表</button>
            <button class="button primary" :disabled="extracting || !sheet || !mappedCount" @click="extractRows"><LoaderCircle v-if="extracting" class="spin" :size="16" /><RefreshCw v-else :size="16" />{{ extracting ? '正在解析并整理…' : '读取功能清单并进入智能识别' }}<ArrowRight v-if="!extracting" :size="15" /></button>
          </div>
        </section>
      </template>
      <div v-else-if="inspected && !inspected.sheets?.length" class="panel empty-block"><FileSpreadsheet :size="30" /><strong>未识别到可用的数据表</strong><span>请确认上传的文件包含 Excel 工作表或 Word 表格，然后重新上传。</span></div>
    </template>
  </div>
</template>
