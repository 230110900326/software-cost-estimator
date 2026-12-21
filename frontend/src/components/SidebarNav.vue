<script setup>
import {
  LayoutDashboard, FolderKanban, History, Upload, Sparkles,
  Calculator, FileText, SlidersHorizontal, Users, Settings, ShieldCheck, Check, Wallet, LayoutTemplate,
} from 'lucide-vue-next'

defineProps({
  active: String,
  projectName: String,
  staticPreview: Boolean,
  currentStep: { type: Number, default: -1 },
  maxStep: { type: Number, default: 0 },
})
const emit = defineEmits(['navigate'])

const workspace = [
  ['dashboard', '工作台', LayoutDashboard], ['projects', '项目管理', FolderKanban], ['budget', '预算管理', Wallet], ['history', '评估历史', History],
]
const steps = [
  ['import', '资料导入', '上传文件与字段映射', Upload],
  ['identify', '智能识别与审核', '功能分类与人工确认', Sparkles],
  ['cost', '费用测算', '测算方案并保存版本', Calculator],
  ['reports', '报告中心', '生成并下载评估报告', FileText],
]
const management = [
  ['parameters', '计价参数', SlidersHorizontal], ['templates', '评估模板设置', LayoutTemplate], ['access', '用户与权限', Users], ['settings', '系统设置', Settings],
]
</script>

<template>
  <aside class="sidebar">
    <div class="brand">
      <img class="brand-mark" src="/softcost-mark.png" alt="" />
      <div class="brand-copy"><strong>SoftCost</strong><small>IFPUG 软件造价评估平台</small></div>
    </div>
    <nav class="nav-groups" aria-label="全局导航">
      <section class="nav-group">
        <div class="sidebar-section-label">工作空间</div>
        <button v-for="[key, label, Icon] in workspace" :key="key" class="nav-item"
          :class="{ active: active === key }" @click="emit('navigate', key)">
          <component :is="Icon" :size="15" /><span>{{ label }}</span>
        </button>
      </section>
      <section class="nav-group">
        <div class="sidebar-section-label">评估流程</div>
        <div class="workflow-steps">
          <button v-for="([key, label, hint, Icon], index) in steps" :key="key" class="workflow-step"
            :class="{ active: currentStep === index, complete: maxStep > index }"
            :disabled="index > maxStep" :title="index > maxStep ? '请先完成上一步' : label"
            @click="index <= maxStep && emit('navigate', key)">
            <span class="workflow-index"><Check v-if="maxStep > index" :size="13" /><template v-else>{{ index + 1 }}</template></span>
            <span class="workflow-copy"><strong>{{ label }}</strong><small>{{ hint }}</small></span>
            <component :is="Icon" :size="14" class="workflow-icon" />
          </button>
        </div>
      </section>
      <section class="nav-group">
        <div class="sidebar-section-label">系统管理</div>
        <button v-for="[key, label, Icon] in management" :key="key" class="nav-item"
          :class="{ active: active === key }" @click="emit('navigate', key)">
          <component :is="Icon" :size="15" /><span>{{ label }}</span>
        </button>
      </section>
    </nav>
    <div v-if="projectName" class="sidebar-project">
      <span>当前评估项目</span><strong :title="projectName">{{ projectName }}</strong>
    </div>
    <div class="sidebar-trust">
      <ShieldCheck :size="17" />
      <div><strong>{{ staticPreview ? '静态界面预览' : '服务已连接' }}</strong><span>规则计算 · 人工确认 · 全程留痕</span></div>
    </div>
  </aside>
</template>
