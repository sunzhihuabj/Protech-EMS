<template>
  <!-- AI 对话工作台（V26）：经主应用代理调用 AI 网关（Hermes 引擎 AI-CHAT 契约），历史上下文随载荷传递 -->
  <div class="pl-page ai-chat-page">
    <el-card shadow="never" :body-style="{ padding: 0 }" class="chat-card">
      <div slot="header" class="chat-head">
        <b>AI 助手</b>
        <span class="chat-engine">引擎：Hermes Agent（{{ engineModel }}）· 无 mock，引擎不可用自动降级提示</span>
        <span class="spacer"></span>
        <el-button size="mini" @click="clearHistory">清空对话</el-button>
      </div>

      <div ref="msgList" class="msg-list">
        <div v-if="messages.length === 0" class="chat-empty">
          <i class="el-icon-chat-dot-round"></i>
          <p>向 AI 助手提问，例如：</p>
          <ul>
            <li @click="quick('合同备案需要哪些要素？')">合同备案需要哪些要素？</li>
            <li @click="quick('库存台账和缓存不一致时系统怎么处理？')">库存台账和缓存不一致时系统怎么处理？</li>
            <li @click="quick('九板看板的红灯升级规则是什么？')">九板看板的红灯升级规则是什么？</li>
          </ul>
        </div>
        <div v-for="(m, idx) in messages" :key="idx" class="msg-row" :class="m.role">
          <div class="msg-avatar"><i :class="m.role === 'user' ? 'el-icon-user' : 'el-icon-cpu'"></i></div>
          <div class="msg-bubble">
            <div class="msg-text">{{ m.text }}</div>
            <div class="msg-meta" v-if="m.meta">{{ m.meta }}</div>
          </div>
        </div>
        <div v-if="thinking" class="msg-row ai">
          <div class="msg-avatar"><i class="el-icon-cpu"></i></div>
          <div class="msg-bubble thinking">Hermes 正在思考…（本地模型约 10~30 秒）</div>
        </div>
      </div>

      <div class="chat-input">
        <el-input v-model="draft" type="textarea" :rows="2" resize="none"
                  placeholder="输入问题，Enter 发送（Shift+Enter 换行）"
                  @keydown.enter.native="onEnter" :disabled="thinking" />
        <el-button type="primary" :loading="thinking" @click="send" class="send-btn">发送</el-button>
      </div>
    </el-card>
  </div>
</template>

<script>
import { showError } from '@/api/request'

export default {
  name: 'AiChat',
  data() {
    return {
      messages: [],
      draft: '',
      thinking: false,
      engineModel: ''
    }
  },
  methods: {
    quick(text) {
      this.draft = text
      this.send()
    },
    onEnter(e) {
      if (e.shiftKey) return
      e.preventDefault()
      this.send()
    },
    send() {
      const text = this.draft.trim()
      if (!text || this.thinking) return
      this.draft = ''
      this.messages.push({ role: 'user', text })
      this.thinking = true
      this.scrollBottom()
      // 近 6 轮历史随载荷传给引擎（无状态 one-shot 的上下文载体）
      const history = this.messages.slice(-7, -1).map(m => ({
        role: m.role === 'user' ? 'USER' : 'AI',
        text: m.text.slice(0, 400)
      }))
      this.$http.post('/ai/chat', { question: text, history }).then(body => {
        this.thinking = false
        if (body.data.status === 'SUCCESS') {
          const d = body.data.data || {}
          const answer = d.reply || d.text || d.analysis || JSON.stringify(d)
          this.messages.push({
            role: 'ai', text: answer,
            meta: `tokens ${body.data.usageTokens || '—'} · ${body.data.agentDurationMs || '—'}ms · 置信度 ${body.data.confidence != null ? body.data.confidence : '—'}`
          })
        } else {
          this.messages.push({ role: 'ai', text: 'AI 服务暂时不可用（已降级）：' + (body.data.reason || '未知原因') + '。请稍后重试，业务流程不受影响。' })
        }
        this.scrollBottom()
      }).catch(err => {
        this.thinking = false
        this.messages.push({ role: 'ai', text: '请求失败：' + (err && err.message ? err.message : '网络异常') })
        this.scrollBottom()
      })
    },
    clearHistory() {
      this.messages = []
    },
    scrollBottom() {
      this.$nextTick(() => {
        const el = this.$refs.msgList
        if (el) el.scrollTop = el.scrollHeight
      })
    }
  },
  mounted() {
    this.$http.get('/ai/agent/config').then(body => {
      this.engineModel = body.data.model || ''
    }).catch(() => {})
  }
}
</script>

<style scoped>
.ai-chat-page { height: calc(100vh - 120px); display: flex; }
.chat-card { flex: 1; display: flex; flex-direction: column; }
.chat-card >>> .el-card__body { flex: 1; display: flex; flex-direction: column; padding: 0; min-height: 0; }
.chat-head { display: flex; align-items: center; gap: 12px; }
.chat-engine { font-size: 12px; color: var(--ink-2); }
.chat-head .spacer { flex: 1; }
.msg-list { flex: 1; overflow-y: auto; padding: 16px; background: var(--surface-2, var(--bg-1, #fafafa)); }
.chat-empty { text-align: center; color: var(--ink-2); padding: 48px 0; }
.chat-empty i { font-size: 48px; }
.chat-empty ul { list-style: none; padding: 0; }
.chat-empty li { display: inline-block; margin: 6px 8px; padding: 6px 14px; border: 1px solid var(--line-2);
  border-radius: 16px; cursor: pointer; font-size: 13px; background: var(--surface); }
.chat-empty li:hover { border-color: var(--accent, #2563eb); }
.msg-row { display: flex; gap: 10px; margin-bottom: 14px; }
.msg-row.user { flex-direction: row-reverse; }
.msg-avatar { width: 30px; height: 30px; border-radius: var(--r-2, 6px); background: var(--sidebar-on, #eef1f6);
  display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.msg-row.user .msg-avatar { background: var(--accent, #2563eb); color: #fff; }
.msg-bubble { max-width: 70%; background: var(--surface); border: 1px solid var(--line-2);
  border-radius: var(--r-3, 8px); padding: 10px 14px; }
.msg-row.user .msg-bubble { background: var(--accent, #2563eb); border-color: transparent; }
.msg-row.user .msg-text { color: #fff; }
.msg-text { white-space: pre-wrap; word-break: break-word; font-size: 14px; line-height: 1.6; }
.msg-meta { font-size: 11px; color: var(--ink-2); margin-top: 6px; }
.msg-row.user .msg-meta { color: rgba(255, 255, 255, 0.7); }
.msg-bubble.thinking { color: var(--ink-2); font-size: 13px; }
.chat-input { border-top: 1px solid var(--line-2); padding: 12px 16px; display: flex; gap: 10px; align-items: flex-end; }
.chat-input >>> .el-textarea__inner { font-family: inherit; }
.send-btn { height: 54px; width: 84px; }
</style>
