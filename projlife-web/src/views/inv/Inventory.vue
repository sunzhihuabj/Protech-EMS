<template>
  <!-- R21 P1-3.3 上帝页拆分：主文件只保留 tab 框架，四个业务域各自异步子组件
       （keep-alive 保留切换前状态；txn-changed 事件通知兄弟 tab 缓存过期） -->
  <div class="pl-page">
    <el-tabs v-model="tab">
      <el-tab-pane label="库存事务" name="txn" />
      <el-tab-pane label="盘点" name="count" />
      <el-tab-pane label="呆滞处置" name="slow" />
      <el-tab-pane label="补货" name="replenish" />
    </el-tabs>
    <!-- R44：页签内容区即一张卡（.pl-tab-body：内边距 + 发丝描边，直贴的表格出血到卡边，规则在 protech-console.css §7） -->
    <div class="pl-tab-body">
      <keep-alive>
        <txn-tab v-if="tab === 'txn'" @txn-changed="onTxnChanged" />
        <count-tab v-else-if="tab === 'count'" />
        <slow-tab v-else-if="tab === 'slow'" />
        <replenish-tab v-else-if="tab === 'replenish'" />
      </keep-alive>
    </div>
  </div>
</template>

<script>
export default {
  name: 'InventoryCenter',
  components: {
    TxnTab: () => import('./inventory/TxnTab.vue'),
    CountTab: () => import('./inventory/CountTab.vue'),
    SlowTab: () => import('./inventory/SlowTab.vue'),
    ReplenishTab: () => import('./inventory/ReplenishTab.vue')
  },
  data() {
    return { tab: 'txn' }
  },
  methods: {
    onTxnChanged() {
      // 库存事务变更 → 切换到其他 tab 时子组件 activated 钩子自行刷新（keep-alive）
    }
  }
}
</script>

<style scoped>
/* R21 拆分后样式随子组件走；此处仅保留页面级占位 */
</style>
