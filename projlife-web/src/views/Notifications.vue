<template>
  <div class="pl-page">
    <el-card shadow="never" :body-style="{ padding: '16px' }">
      <!-- ① PtFilterBar 筛选（grep NotificationController：GET /api/v1/notifications 实参仅
           PageReq(pageNum/pageSize)+unreadOnly(boolean)；isRead/type 筛选后端均不支持，按"不造假"不加。
           两态=全部(false)/未读(true)；PtFilterBar 重置/清空会置 ''，load() 归一化为 false=全部） -->
      <pt-filter-bar :fields="filterFields" :model.sync="query" collapsed @search="onFilter" @reset="onFilter" />

      <!-- ②③④ PtTable：total 接 body.data.total（R32 教训）；时间列 fmtShort（UID-03 列表短格式口径，
           R34 残留已修——fmtShort 必须 methods 挂载，Vue2 模板不解析模块导入）；
           标记已读操作保留（行内 actions，读态门控不变）；空态由 pt-table 内置 PtEmpty（禁裸文案） -->
      <pt-table :columns="columns" :data="records" :loading="loading" :total="total"
                :page.sync="page" @page-change="onPage" aria-label="消息中心"
                empty-type="no-data" empty-label="消息">
        <template slot="toolbar">
          <b>消息中心</b>
        </template>
        <template slot="cell-createdAt" slot-scope="{ row }">{{ fmtShort(row.createdAt) }}</template>
        <template slot="cell-isRead" slot-scope="{ row }">
          <!-- isRead(0/1) 非字典值域，保留原 el-tag info/danger 双态语义 -->
          <el-tag size="mini" :type="row.isRead ? 'info' : 'danger'">{{ row.isRead ? '已读' : '未读' }}</el-tag>
        </template>
        <template slot="actions" slot-scope="{ row }">
          <el-button v-if="!row.isRead" size="mini" type="text" @click="markRead(row)">标记已读</el-button>
        </template>
      </pt-table>
    </el-card>
  </div>
</template>

<script>
import http from '@/api/request'
import { PtFilterBar, PtTable } from '@/components/pt'
import { fmtShort } from '@/utils/format'

export default {
  name: 'Notifications',
  components: { PtFilterBar, PtTable },
  data() {
    return {
      // 后端唯一筛选参数 unreadOnly(boolean)：false=全部 / true=未读
      filterFields: [
        { prop: 'unreadOnly', label: '读态', type: 'select', options: [
          { value: false, label: '全部' }, { value: true, label: '未读' }
        ] }
      ],
      columns: [
        { prop: 'title', label: '标题', minWidth: 200 },
        { prop: 'content', label: '内容', minWidth: 280 },
        { prop: 'createdAt', label: '时间', width: 140 },
        { prop: 'isRead', label: '状态', width: 96 }
      ],
      records: [], total: 0, loading: false,
      query: { pageNum: 1, pageSize: 20, unreadOnly: false },
      page: { pageNum: 1, pageSize: 20 }
    }
  },
  mounted() { this.load() },
  methods: {
    // Vue2 模板不解析模块导入：模板用到的 fmtShort 必须 methods 挂载（R34 静默失效教训）
    fmtShort,
    onPage(p) { this.query.pageNum = p.pageNum; this.query.pageSize = p.pageSize; this.load() },
    onFilter() { this.query.pageNum = 1; this.page.pageNum = 1; this.load() },
    load() {
      this.loading = true
      // unreadOnly 归一化为 boolean（'' 重置态/缺省均视为 false=全部，后端 @RequestParam boolean 只认 true/false）
      http.get('/notifications', { params: {
        pageNum: this.query.pageNum, pageSize: this.query.pageSize,
        unreadOnly: this.query.unreadOnly === true
      } }).then(body => {
        this.records = (body.data && body.data.records) || []
        this.total = (body.data && body.data.total) || 0
      }).catch(e => this.$showError(e)).finally(() => { this.loading = false })
    },
    markRead(row) {
      http.put(`/notifications/${row.id}/read`).then(() => {
        this.load()
        this.$store.dispatch('fetchMe')
      }).catch(e => this.$showError(e))
    }
  }
}
</script>
