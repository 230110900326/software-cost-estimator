<script setup>
import { computed } from 'vue'
import {
  ArrowRight, ArrowUpRight, ChevronRight, CircleAlert, CircleCheck, Clock, FileText,
  FolderKanban, Layers, Plus, ClipboardCheck,
} from 'lucide-vue-next'
import { formatDateTime, projectStatusClass, projectStatusLabel } from '../format.js'

const props = defineProps({ dashboard: Object, loading: Boolean, staticPreview: Boolean })
const emit = defineEmits(['navigate', 'open-project'])

const empty = { projectCount: 0, pendingProjects: 0, pendingFeatures: 0, completedProjects: 0, recentProjects: [], todos: [], recentReports: [] }
const data = computed(() => props.dashboard || empty)

const stats = computed(() => [
  { key: 'projects', label: '评估项目', value: data.value.projectCount || 0, hint: '全部项目', icon: FolderKanban, tone: 'default' },
  { key: 'ongoing', label: '进行中', value: data.value.pendingProjects || 0, hint: '评估进行中', icon: Layers, tone: 'default' },
  { key: 'review', label: '待人工确认', value: data.value.pendingFeatures || 0, hint: '待复核功能', icon: ClipboardCheck, tone: (data.value.pendingFeatures || 0) > 0 ? 'warn' : 'default' },
  { key: 'done', label: '已完成', value: data.value.completedProjects || 0, hint: '完成评估', icon: CircleCheck, tone: 'default' },
])

const focus = computed(() => (data.value.recentProjects && data.value.recentProjects[0]) || null)

// 五步流程：资料导入 → 功能识别 → 人工复核 → 费用测算 → 报告生成
const stepDefs = ['资料导入', '功能识别', '人工复核', '费用测算', '报告生成']
const focusSteps = computed(() => {
  const p = focus.value
  if (!p) return stepDefs.map((name, i) => ({ name, state: i === 0 ? 'current' : 'todo' }))
  const done = [
    (p.featureCount || 0) > 0,
    ((p.confirmedCount || 0) + (p.pendingCount || 0)) > 0,
    (p.pendingCount || 0) === 0 && (p.confirmedCount || 0) > 0,
    p.status === 'READY' || p.status === 'COMPLETED' || (p.versionCount || 0) > 0,
    p.status === 'COMPLETED' || !!p.lastReportName,
  ]
  let current = done.indexOf(false)
  if (current === -1) current = stepDefs.length
  return stepDefs.map((name, i) => ({
    name,
    state: i < current ? 'done' : i === current ? 'current' : 'todo',
  }))
})

const activities = computed(() => {
  const items = []
  const p = focus.value
  if (p) {
    if (p.updatedAt) items.push({ at: p.updatedAt, text: `项目状态更新为「${projectStatusLabel(p.status)}」` })
    if (p.createdAt) items.push({ at: p.createdAt, text: `创建了评估项目「${p.name}」` })
  }
  for (const r of (data.value.recentReports || []).slice(0, 3)) {
    items.push({ at: r.createdAt, text: `生成${r.draft ? '草稿' : '正式'}报告「${r.fileName}」` })
  }
  return items
    .filter((i) => i.at)
    .sort((a, b) => new Date(b.at) - new Date(a.at))
    .slice(0, 5)
})

function todoTarget(type) {
  return { review: 'review', cost: 'cost', reports: 'reports', import: 'import' }[type] || 'projects'
}
</script>

<template>
  <div class="wb">
    <div v-if="staticPreview" class="wb-preview">
      <CircleAlert :size="16" /><span>当前为静态界面预览，后端未连接，工作台数据与报告生成不可用。</span>
    </div>

    <header class="wb-head">
      <div>
        <h1>工作台</h1>
        <p>管理项目、跟踪评估进度与查看报告</p>
      </div>
      <button class="wb-btn wb-btn-primary" @click="emit('navigate', 'import')">
        <Plus :size="15" />新建评估项目
      </button>
    </header>

    <section class="wb-stats">
      <button v-for="s in stats" :key="s.key" class="wb-stat" :class="s.tone" @click="emit('navigate', 'projects')">
        <span class="wb-stat-label">{{ s.label }}</span>
        <span class="wb-stat-value">{{ s.value }}</span>
        <span class="wb-stat-hint">{{ s.hint }}</span>
        <span class="wb-stat-icon"><component :is="s.icon" :size="16" /></span>
        <ArrowUpRight class="wb-stat-arrow" :size="14" />
      </button>
    </section>

    <div class="wb-main">
      <section class="wb-card wb-focus">
        <div class="wb-card-head">
          <h2>当前项目</h2>
          <button class="wb-link" @click="emit('navigate', 'projects')">全部项目<ChevronRight :size="13" /></button>
        </div>

        <div v-if="!focus" class="wb-focus-empty">
          <FolderKanban :size="26" />
          <strong>还没有评估项目</strong>
          <span>新建项目并导入 Excel 或 Word 功能清单，开始一次造价评估。</span>
          <button class="wb-btn wb-btn-primary wb-btn-sm" @click="emit('navigate', 'import')"><Plus :size="14" />新建评估项目</button>
        </div>

        <div v-else class="wb-focus-body">
          <div class="wb-focus-top">
            <span class="wb-focus-thumb"><FileText :size="20" /></span>
            <div class="wb-focus-meta">
              <h3 :title="focus.name">{{ focus.name }}</h3>
              <p>{{ focus.featureCount || 0 }} 项功能 · 更新于 {{ formatDateTime(focus.updatedAt) }}</p>
            </div>
            <span class="wb-badge" :class="projectStatusClass(focus.status)">{{ projectStatusLabel(focus.status) }}</span>
          </div>

          <ol class="wb-steps">
            <li v-for="(st, i) in focusSteps" :key="st.name" class="wb-step" :class="st.state">
              <span class="wb-step-dot">
                <CircleCheck v-if="st.state === 'done'" :size="15" />
                <template v-else>{{ i + 1 }}</template>
              </span>
              <span class="wb-step-name">{{ st.name }}</span>
              <span v-if="i < focusSteps.length - 1" class="wb-step-line"></span>
            </li>
          </ol>

          <div class="wb-focus-foot">
            <div class="wb-progress">
              <div class="wb-progress-track"><span :style="{ width: `${Math.round(focus.completionRate || 0)}%` }"></span></div>
              <small>整体进度 {{ Math.round(focus.completionRate || 0) }}%</small>
            </div>
            <button class="wb-btn wb-btn-primary wb-btn-sm" @click="emit('open-project', focus.id)">进入项目<ArrowRight :size="14" /></button>
          </div>
        </div>
      </section>

      <div class="wb-side">
        <section class="wb-card">
          <div class="wb-card-head"><h2>待办事项</h2></div>
          <div v-if="!data.todos?.length" class="wb-todo-empty"><CircleCheck :size="18" /><span>暂无待办，所有确认均已处理</span></div>
          <ul v-else class="wb-todo">
            <li v-for="todo in data.todos" :key="todo.type">
              <button class="wb-todo-row" @click="emit('navigate', todoTarget(todo.type))">
                <span class="wb-todo-count">{{ todo.count }}</span>
                <span class="wb-todo-text">{{ todo.text }}</span>
                <ChevronRight class="wb-todo-arrow" :size="15" />
              </button>
            </li>
          </ul>
        </section>

        <section class="wb-card">
          <div class="wb-card-head"><h2>最近动态</h2></div>
          <div v-if="!activities.length" class="wb-todo-empty"><Clock :size="18" /><span>暂无动态记录</span></div>
          <ol v-else class="wb-activity">
            <li v-for="(a, i) in activities" :key="i">
              <span class="wb-activity-dot"></span>
              <div>
                <p>{{ a.text }}</p>
                <time>{{ formatDateTime(a.at) }}</time>
              </div>
            </li>
          </ol>
        </section>
      </div>
    </div>

    <section class="wb-card wb-reports">
      <div class="wb-card-head">
        <h2>最近报告</h2>
        <button class="wb-link" @click="emit('navigate', 'reports')">报告中心<ChevronRight :size="13" /></button>
      </div>
      <div v-if="!data.recentReports?.length" class="wb-reports-empty">
        <FileText :size="22" />
        <div><strong>暂无报告</strong><span>完成评估后即可生成正式报告。</span></div>
      </div>
      <ul v-else class="wb-report-list">
        <li v-for="r in data.recentReports" :key="r.id">
          <button class="wb-report-row" @click="emit('navigate', 'reports')">
            <FileText :size="16" />
            <span class="wb-report-name">{{ r.fileName }}</span>
            <span class="wb-report-sub">{{ r.projectName }} · {{ r.format.toUpperCase() }} · {{ formatDateTime(r.createdAt) }}</span>
            <span class="wb-badge" :class="r.draft ? 'warning' : 'success'">{{ r.draft ? '内部草稿' : '正式版' }}</span>
          </button>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.wb { display: flex; flex-direction: column; gap: 18px; }
.wb-preview { display: flex; align-items: center; gap: 8px; padding: 9px 13px; color: #405470; font-size: 12px; background: #f1f5fb; border: 1px solid #d8e2f0; border-radius: 7px; }
.wb-preview svg { color: var(--primary); flex: 0 0 auto; }

.wb-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; }
.wb-head h1 { color: #141c2b; font-size: 22px; font-weight: 700; letter-spacing: -.01em; }
.wb-head p { margin-top: 5px; color: var(--muted); font-size: 12.5px; }

.wb-btn { display: inline-flex; align-items: center; gap: 6px; height: 36px; padding: 0 14px; border: 1px solid transparent; border-radius: 7px; font-size: 13px; font-weight: 600; transition: background .15s, border-color .15s, box-shadow .15s; }
.wb-btn-primary { color: #fff; background: var(--primary); }
.wb-btn-primary:hover { background: var(--primary-hover); }
.wb-btn-sm { height: 32px; padding: 0 12px; font-size: 12.5px; }
.wb-link { display: inline-flex; align-items: center; gap: 2px; color: var(--muted); background: none; border: 0; font-size: 12.5px; font-weight: 500; }
.wb-link:hover { color: var(--primary); }

.wb-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; }
.wb-stat { position: relative; display: grid; grid-template-columns: 1fr auto; align-items: start; gap: 2px 10px; padding: 16px 18px; text-align: left; background: var(--surface); border: 1px solid var(--line); border-radius: 10px; transition: border-color .15s, box-shadow .15s; }
.wb-stat:hover { border-color: var(--line-strong); box-shadow: 0 2px 8px rgba(16, 24, 40, .05); }
.wb-stat-label { color: var(--muted); font-size: 12.5px; font-weight: 500; }
.wb-stat-value { grid-row: 2; grid-column: 1; color: #141c2b; font-size: 27px; line-height: 1.15; font-weight: 700; font-variant-numeric: tabular-nums; }
.wb-stat-hint { grid-row: 3; grid-column: 1; color: var(--muted-light); font-size: 11.5px; }
.wb-stat-icon { grid-row: 1; grid-column: 2; color: var(--muted-light); }
.wb-stat-arrow { grid-row: 1 / span 3; grid-column: 2; align-self: end; color: #c3cbd6; transition: color .15s; }
.wb-stat:hover .wb-stat-arrow { color: var(--primary); }
.wb-stat.warn .wb-stat-value { color: var(--warning); }
.wb-stat.warn .wb-stat-icon { color: var(--warning); }

.wb-main { display: grid; grid-template-columns: 1.55fr 1fr; gap: 16px; align-items: start; }
.wb-card { background: var(--surface); border: 1px solid var(--line); border-radius: 10px; }
.wb-card-head { display: flex; align-items: center; justify-content: space-between; padding: 15px 18px 12px; }
.wb-card-head h2 { color: #202a3a; font-size: 14px; font-weight: 650; }

.wb-focus-body { padding: 0 18px 18px; }
.wb-focus-top { display: flex; align-items: center; gap: 12px; }
.wb-focus-thumb { width: 42px; height: 42px; flex: 0 0 42px; display: grid; place-items: center; color: var(--primary); background: var(--primary-soft); border-radius: 9px; }
.wb-focus-meta { flex: 1; min-width: 0; }
.wb-focus-meta h3 { overflow: hidden; color: #1b2536; font-size: 15px; font-weight: 650; text-overflow: ellipsis; white-space: nowrap; }
.wb-focus-meta p { margin-top: 4px; color: var(--muted); font-size: 12px; }
.wb-badge { display: inline-flex; align-items: center; padding: 4px 9px; border-radius: 6px; font-size: 11.5px; font-weight: 550; white-space: nowrap; }
.wb-badge.primary { color: var(--primary); background: var(--primary-soft); }
.wb-badge.success { color: var(--success); background: var(--success-soft); }
.wb-badge.warning { color: var(--warning); background: var(--warning-soft); }
.wb-badge.danger { color: var(--danger); background: var(--danger-soft); }
.wb-badge.neutral { color: #5f6b7e; background: #eef1f5; }

.wb-steps { display: flex; align-items: flex-start; margin: 20px 0 18px; list-style: none; padding: 0; }
.wb-step { flex: 1; display: flex; flex-direction: column; align-items: center; position: relative; text-align: center; }
.wb-step-dot { z-index: 1; width: 26px; height: 26px; display: grid; place-items: center; color: var(--muted-light); font-size: 12px; font-weight: 600; background: #fff; border: 1.5px solid var(--line-strong); border-radius: 50%; }
.wb-step-name { margin-top: 8px; color: var(--muted); font-size: 12px; }
.wb-step-line { position: absolute; top: 13px; left: 50%; width: 100%; height: 1.5px; background: var(--line); }
.wb-step.done .wb-step-dot { color: var(--success); background: var(--success-soft); border-color: transparent; }
.wb-step.done .wb-step-name { color: #3d4758; }
.wb-step.done .wb-step-line { background: var(--success); }
.wb-step.current .wb-step-dot { color: #fff; background: var(--primary); border-color: var(--primary); }
.wb-step.current .wb-step-name { color: var(--primary); font-weight: 600; }

.wb-focus-foot { display: flex; align-items: center; justify-content: space-between; gap: 18px; padding-top: 16px; border-top: 1px solid var(--line); }
.wb-progress { flex: 1; }
.wb-progress-track { height: 6px; overflow: hidden; background: #eaeef4; border-radius: 999px; }
.wb-progress-track span { display: block; height: 100%; background: var(--primary); border-radius: inherit; transition: width .3s; }
.wb-progress small { display: block; margin-top: 7px; color: var(--muted); font-size: 11.5px; }

.wb-side { display: flex; flex-direction: column; gap: 16px; }
.wb-todo { list-style: none; margin: 0; padding: 0 10px 10px; }
.wb-todo-row { width: 100%; display: grid; grid-template-columns: auto 1fr auto; align-items: center; gap: 12px; padding: 11px 8px; text-align: left; background: none; border: 0; border-top: 1px solid #f0f3f7; border-radius: 6px; }
.wb-todo li:first-child .wb-todo-row { border-top: 0; }
.wb-todo-row:hover { background: #f7f9fc; }
.wb-todo-count { min-width: 30px; padding: 3px 8px; color: var(--warning); font-size: 14px; font-weight: 700; text-align: center; background: var(--warning-soft); border-radius: 6px; font-variant-numeric: tabular-nums; }
.wb-todo-text { color: #3d4758; font-size: 13px; }
.wb-todo-arrow { color: #c3cbd6; }
.wb-todo-empty, .wb-focus-empty { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 26px 20px; color: var(--muted-light); text-align: center; }
.wb-todo-empty { flex-direction: row; justify-content: center; gap: 7px; padding: 22px; font-size: 12.5px; }
.wb-focus-empty strong { color: #344054; font-size: 13.5px; }
.wb-focus-empty span { max-width: 320px; color: var(--muted); font-size: 12px; line-height: 1.5; }
.wb-focus-empty .wb-btn { margin-top: 6px; }

.wb-activity { list-style: none; margin: 0; padding: 2px 18px 16px; }
.wb-activity li { position: relative; display: flex; gap: 11px; padding: 9px 0; }
.wb-activity li:not(:last-child)::before { content: ''; position: absolute; left: 3.5px; top: 20px; bottom: -4px; width: 1px; background: var(--line); }
.wb-activity-dot { flex: 0 0 8px; width: 8px; height: 8px; margin-top: 5px; background: var(--primary); border-radius: 50%; }
.wb-activity p { color: #3d4758; font-size: 12.5px; line-height: 1.45; }
.wb-activity time { display: block; margin-top: 3px; color: var(--muted-light); font-size: 11px; }

.wb-reports { margin-top: 2px; }
.wb-reports-empty { display: flex; align-items: center; gap: 12px; padding: 20px 18px 24px; color: var(--muted-light); }
.wb-reports-empty svg { color: #c3cbd6; }
.wb-reports-empty strong { display: block; color: #344054; font-size: 13px; }
.wb-reports-empty span { display: block; margin-top: 3px; color: var(--muted); font-size: 12px; }
.wb-report-list { list-style: none; margin: 0; padding: 0 12px 12px; }
.wb-report-row { width: 100%; display: grid; grid-template-columns: auto minmax(0, 1.1fr) minmax(0, 1.4fr) auto; align-items: center; gap: 12px; padding: 11px 8px; color: var(--muted); text-align: left; background: none; border: 0; border-top: 1px solid #f0f3f7; border-radius: 6px; }
.wb-report-list li:first-child .wb-report-row { border-top: 0; }
.wb-report-row:hover { background: #f7f9fc; }
.wb-report-row > svg { color: var(--primary); }
.wb-report-name { overflow: hidden; color: #2b3648; font-size: 13px; font-weight: 550; text-overflow: ellipsis; white-space: nowrap; }
.wb-report-sub { overflow: hidden; color: var(--muted); font-size: 11.5px; text-overflow: ellipsis; white-space: nowrap; }

@media (max-width: 1080px) {
  .wb-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .wb-main { grid-template-columns: 1fr; }
}
@media (max-width: 560px) {
  .wb-stats { grid-template-columns: 1fr; }
  .wb-report-row { grid-template-columns: auto minmax(0, 1fr) auto; }
  .wb-report-sub { display: none; }
}
</style>
