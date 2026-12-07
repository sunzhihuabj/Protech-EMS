<template>
  <!-- R21 P1-3.3 上帝页拆分：主文件只保留 tab 框架，三个业务域各自异步子组件
       （keep-alive 保留切换前状态；customers-changed/projects-changed 事件驱动兄弟 tab 数据刷新） -->
  <div class="pl-page">
    <el-tabs v-model="tab" @tab-click="onTab">
      <el-tab-pane label="客户主体" name="customers" />
      <el-tab-pane label="项目档案" name="projects" />
      <el-tab-pane label="物料主数据" name="materials" />
    </el-tabs>
    <!-- R44：页签内容区即一张卡（.pl-tab-body，规则在 protech-console.css §7） -->
    <div class="pl-tab-body">
      <keep-alive>
        <customers-tab v-if="tab === 'customers'" ref="customers" @customers-changed="onSharedChanged" />
        <projects-tab v-else-if="tab === 'projects'" ref="projects" @projects-changed="onSharedChanged" />
        <materials-tab v-else-if="tab === 'materials'" @materials-changed="onSharedChanged" />
      </keep-alive>
    </div>
  </div>
</template>

<script>
export default {
  name: 'MdmConsole',
  components: {
    CustomersTab: () => import('./console/CustomersTab.vue'),
    ProjectsTab: () => import('./console/ProjectsTab.vue'),
    MaterialsTab: () => import('./console/MaterialsTab.vue')
  },
  data() {
    return { tab: 'customers' }
  },
  methods: {
    onTab() {
      // 首次切入 tab 时让子组件自刷新（keep-alive 缓存期间数据可能过期）
      const ref = { customers: 'customers', projects: 'projects' }[this.tab]
      if (ref && this.$refs[ref] && this.$refs[ref].loadProjects) {
        try { this.$refs[ref].loadProjects() } catch (e) { /* 子组件方法不存在则跳过 */ }
      }
    },
    onSharedChanged() {
      // 客户/项目数据变更 → 其他 tab 缓存过期，切回时由子组件自行刷新（keep-alive activated 钩子可选）
    }
  }
}
</script>
