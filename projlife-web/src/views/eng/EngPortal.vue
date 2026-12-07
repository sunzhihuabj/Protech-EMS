<template>
  <!-- R21 P1-3.3 上帝页拆分：主文件只保留 tab 框架，五个业务域各自异步子组件
       （keep-alive 保留切换前状态；首访才加载对应 chunk，首屏不再拖 37KB 全量） -->
  <div class="pl-page">
    <el-tabs v-model="tab">
      <el-tab-pane label="派工" name="dispatch" />
      <el-tab-pane label="日常记录" name="records" />
      <el-tab-pane label="售后工单" name="after" />
      <el-tab-pane label="班组人员" name="crew" />
      <el-tab-pane label="机组与整改" name="units" />
    </el-tabs>
    <!-- R44：页签内容区即一张卡（.pl-tab-body，规则在 protech-console.css §7） -->
    <div class="pl-tab-body">
      <keep-alive>
        <dispatch-tab v-if="tab === 'dispatch'" />
        <records-tab v-else-if="tab === 'records'" />
        <after-tab v-else-if="tab === 'after'" />
        <crew-tab v-else-if="tab === 'crew'" />
        <units-tab v-else-if="tab === 'units'" />
      </keep-alive>
    </div>
  </div>
</template>

<script>
export default {
  name: 'EngPortal',
  components: {
    DispatchTab: () => import('./portal/DispatchTab.vue'),
    RecordsTab: () => import('./portal/RecordsTab.vue'),
    AfterTab: () => import('./portal/AfterTab.vue'),
    CrewTab: () => import('./portal/CrewTab.vue'),
    UnitsTab: () => import('./portal/UnitsTab.vue')
  },
  data() {
    return { tab: 'dispatch' }
  }
}
</script>
