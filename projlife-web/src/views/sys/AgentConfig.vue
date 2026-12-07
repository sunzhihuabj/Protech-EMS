<template>
  <!-- Hermes Agent 配置面板（V25 迁移）：唯一 AI 引擎的运行参数/输出规则/测试调用 -->
  <div class="pl-page">
    <pt-form-section title="Hermes Agent 引擎参数（保存后 30s 内热生效，无需重启网关）">
      <el-form label-width="140px" size="small" :model="form">
        <el-row :gutter="16">
          <el-col :span="12"><el-form-item label="推理模型">
            <el-input v-model.trim="form.model" placeholder="z-ai/glm-5.3-flash" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="推理档位">
            <el-select v-model="form.reasoning" style="width:100%">
              <el-option v-for="r in reasonings" :key="r" :value="r" :label="dictLabel(REASONING, r)" />
            </el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="工具集（逗号分隔）">
            <el-input v-model.trim="form.toolsets" placeholder="memory（留空=默认；业务调用建议最小集）" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="最大轮数">
            <el-input-number v-model="form.maxTurns" :min="1" :max="20" style="width:100%" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="进程超时（ms）">
            <el-input-number v-model="form.timeoutMs" :min="30000" :max="600000" :step="10000" style="width:100%" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="WSL 发行版">
            <el-input v-model.trim="form.wslDistro" placeholder="Ubuntu" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="交叉验证">
            <el-switch v-model="form.crossCheck" active-text="开启（AI-001 双模型复核）" inactive-text="关闭" />
            <div style="font-size:12px;color:var(--ink-2)">开启后合同风险分析由 {{ form.crossModel }} 独立复核，结论并陈（tokens 翻倍）</div>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="复核模型">
            <el-input v-model.trim="form.crossModel" placeholder="google/gemma-4-e4b" />
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="动手模式">
            <el-switch v-model="form.allowHands" active-text="允许（对话页'动手'档才可用）" inactive-text="禁止" />
            <div style="font-size:12px;color:var(--ink-2)">开启后 AI 对话'动手'档可执行文件/终端操作（有审计与限额），默认禁止</div>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="动手白名单">
            <el-input v-model.trim="form.handsOperators" maxlength="500"
                      placeholder="逗号分隔用户编码，留空=全部拒绝动手档" />
            <div style="font-size:12px;color:var(--ink-2)">仅白名单内用户可使用'动手'档（≤500 字符）</div>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="日配额">
            <el-input-number v-model="form.dailyCallLimit" :min="0" :max="10000" style="width:100%" />
            <div style="font-size:12px;color:var(--ink-2)">'动手'档单日调用上限，0=不限（0-10000）</div>
          </el-form-item></el-col>
          <el-col :span="24"><el-form-item label="hermes 路径">
            <el-input v-model.trim="form.hermesBinary" placeholder="/home/.../venv/bin/hermes" />
          </el-form-item></el-col>
          <el-col :span="24"><el-form-item label="输出规则">
            <el-input v-model="form.outputRules" type="textarea" :rows="3" maxlength="500"
                      placeholder="追加到系统提示词末尾的管理员强制规则，如：置信度低于 0.6 时必须输出不确定标记" />
          </el-form-item></el-col>
        </el-row>
      </el-form>
      <div style="display:flex;gap:8px;align-items:center">
        <el-button size="small" type="primary" v-permission="'ai:agent:config'" :loading="saving"
                   @click="save">保存配置</el-button>
        <el-button size="small" v-permission="'ai:agent:config'" :loading="testing"
                   @click="runTest">测试调用（走完整链路，最长约 3 分钟）</el-button>
        <span style="font-size:12px;color:var(--ink-2)">
          引擎：hermes chat --oneshot（WSL {{ form.wslDistro }}）· 全部 AI 编号单引擎无 mock，失败自动 DEGRADED 不阻塞业务
        </span>
      </div>
    </pt-form-section>

    <el-card v-if="testResult" shadow="never" :body-style="{ padding: '16px' }" style="margin-top:16px">
      <div slot="header" style="font-weight:600">测试调用结果（AI-PING → 网关 → WSL Hermes）</div>
      <el-descriptions :column="2" size="small" border>
        <el-descriptions-item label="status">
          <pt-status-tag :value="testResult.status" :dict="'SUCCESS:成功,DEGRADED:降级,FAILED:失败'" />
        </el-descriptions-item>
        <el-descriptions-item label="总耗时">{{ testResult.wallMs }} ms</el-descriptions-item>
        <el-descriptions-item label="agent 耗时">{{ testResult.agentDurationMs || '—' }} ms</el-descriptions-item>
        <el-descriptions-item label="tokens">{{ testResult.usageTokens || '—' }}</el-descriptions-item>
        <el-descriptions-item label="置信度">{{ testResult.confidence != null ? testResult.confidence : '—' }}</el-descriptions-item>
        <el-descriptions-item label="模型版本">{{ testResult.modelVersion || '—' }}</el-descriptions-item>
        <el-descriptions-item label="回答文本" :span="2">{{ agentText }}</el-descriptions-item>
        <el-descriptions-item v-if="testResult.reason" label="降级原因" :span="2">{{ testResult.reason }}</el-descriptions-item>
      </el-descriptions>
    </el-card>
  </div>
</template>

<script>
import { PtFormSection, PtStatusTag } from '@/components/pt'
import { REASONING, dictLabel } from '@/dicts/common'
import http, { showError } from '@/api/request'

export default {
  name: 'SysAgentConfig',
  components: { PtFormSection, PtStatusTag },
  data() {
    return {
      // Vue2 模板不解析模块导入：模板用到的字典常量/函数必须挂 data/methods（否则渲染期抛错、整页空白）
      REASONING,
      form: {
        model: 'z-ai/glm-5.3-flash', reasoning: 'minimal', toolsets: 'memory',
        maxTurns: 3, timeoutMs: 180000, allowHands: false, crossCheck: false, crossModel: 'google/gemma-4-e4b',
        handsOperators: '', dailyCallLimit: 200,
        outputRules: '', wslDistro: 'Ubuntu',
        hermesBinary: '/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes'
      },
      reasonings: ['none', 'minimal', 'low', 'medium', 'high'],
      saving: false, testing: false, testResult: null
    }
  },
  computed: {
    agentText() {
      const data = this.testResult && this.testResult.data
      if (!data) return '—'
      if (typeof data.text === 'string') return data.text
      return JSON.stringify(data)
    }
  },
  mounted() { this.load() },
  methods: {
    dictLabel,
    load() {
      http.get('/ai/agent/config').then(body => { this.form = body.data }).catch(showError)
    },
    save() {
      this.saving = true
      http.put('/ai/agent/config', this.form).then(body => {
        this.form = body.data
        this.$message.success('配置已保存，30s 内热生效')
      }).catch(showError).finally(() => { this.saving = false })
    },
    runTest() {
      this.testing = true
      this.testResult = null
      http.post('/ai/agent/test', {}).then(body => {
        this.testResult = body.data
        if (body.data.status === 'SUCCESS') {
          this.$message.success(`链路正常（${body.data.wallMs}ms）`)
        } else {
          this.$message.warning(`链路降级：${body.data.reason || '未知原因'}`)
        }
      }).catch(showError).finally(() => { this.testing = false })
    }
  }
}
</script>
