<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { LoaderCircle, Save, X } from 'lucide-vue-next'
import { api } from '../api.js'

const props = defineProps({ project: { type: Object, required: true }, templateNames: { type: Object, default: () => ({}) } })
const emit = defineEmits(['close', 'saved'])
const form = ref({
  name: props.project.name || '',
  description: props.project.description || '',
  templateId: props.project.templateId || 'standard',
})
const saving = ref(false)
const error = ref('')

function close() {
  if (!saving.value) emit('close')
}

function onKeydown(event) {
  if (event.key === 'Escape') close()
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

async function save() {
  if (!form.value.name.trim()) { error.value = '请填写项目名称'; return }
  saving.value = true
  error.value = ''
  try {
    const detail = await api(`/api/v1/projects/${props.project.id}`, {
      method: 'PUT',
      body: {
        name: form.value.name.trim(),
        description: form.value.description.trim(),
        templateId: form.value.templateId,
      },
    })
    emit('saved', detail)
  } catch (exception) {
    error.value = exception.message
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="project-dialog-backdrop" @click.self="close">
    <form class="project-dialog" role="dialog" aria-modal="true" aria-labelledby="project-dialog-title" @submit.prevent="save">
      <div class="project-dialog-head">
        <div><h2 id="project-dialog-title">编辑项目</h2><p>修改项目名称、说明和评估口径；现有计价参数不会重置。</p></div>
        <button type="button" class="icon-button" title="关闭" :disabled="saving" @click="close"><X :size="16" /></button>
      </div>
      <div class="project-dialog-body">
        <label class="field"><span>项目名称 *</span><input v-model="form.name" maxlength="120" autofocus @input="error = ''" /></label>
        <label class="field"><span>评估模板</span><select v-model="form.templateId"><option v-for="(name, id) in templateNames" :key="id" :value="id">{{ id === project.templateId ? project.templateName || name : name }}</option></select></label>
        <label class="field"><span>项目说明</span><textarea v-model="form.description" rows="4" placeholder="评估范围、建设背景或补充说明"></textarea></label>
        <p v-if="error" class="project-dialog-error" role="alert">{{ error }}</p>
      </div>
      <div class="project-dialog-actions">
        <button type="button" class="button secondary" :disabled="saving" @click="close">取消</button>
        <button type="submit" class="button primary" :disabled="saving"><LoaderCircle v-if="saving" class="spin" :size="15" /><Save v-else :size="15" />{{ saving ? '正在保存…' : '保存修改' }}</button>
      </div>
    </form>
  </div>
</template>
