<script setup>
import { ShieldCheck, UserRound, UsersRound, LockKeyhole } from 'lucide-vue-next'
</script>

<template>
  <div class="view-stack">
    <div class="section-toolbar"><div><h2>用户与权限</h2><p>当前部署采用本地单用户模式，保留角色与权限扩展点。</p></div><span class="badge success"><ShieldCheck :size="12" />本地安全模式</span></div>
    <div class="info-banner"><LockKeyhole :size="17" /><div><strong>当前访问身份：本地评估负责人</strong><span>已通过服务端受控目录保存资料并记录关键操作。启用团队协作时，可接入登录、项目成员与审核权限。</span></div></div>
    <div class="role-grid">
      <section class="panel role-card"><span class="role-icon"><UserRound :size="20" /></span><h3>管理员</h3><p>维护计价参数、系统设置、用户与权限，管理全部项目。</p><span class="badge neutral">规划角色</span></section>
      <section class="panel role-card active-role"><span class="role-icon"><UsersRound :size="20" /></span><h3>评估人员</h3><p>创建项目、导入资料、智能识别、人工确认、测算并生成报告。</p><span class="badge success">当前角色</span></section>
      <section class="panel role-card"><span class="role-icon"><ShieldCheck :size="20" /></span><h3>审核人员</h3><p>复核关键调整与质量检查结果，确认正式报告交付。</p><span class="badge neutral">规划角色</span></section>
    </div>
    <section class="panel"><div class="panel-head padded"><div><h2>权限矩阵</h2><p>协作接口已按角色预留</p></div></div><div class="table-wrap"><table class="permissions-table"><thead><tr><th>能力</th><th>管理员</th><th>评估人员</th><th>审核人员</th></tr></thead><tbody><tr><td>查看项目</td><td>全部</td><td>授权项目</td><td>授权项目</td></tr><tr><td>导入与人工调整</td><td>✓</td><td>✓</td><td>只读复核</td></tr><tr><td>确认与生成正式报告</td><td>✓</td><td>✓</td><td>✓</td></tr><tr><td>用户、参数与系统设置</td><td>✓</td><td>—</td><td>—</td></tr></tbody></table></div></section>
  </div>
</template>
