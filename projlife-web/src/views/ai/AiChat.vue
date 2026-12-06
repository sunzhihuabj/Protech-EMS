<template>
  <!-- AI 对话工作台 V3：布局范式取自 豆包（左栏会话历史）+ WorkBuddy（执行阶段/中断/搜索/粘贴图）+ TRAE SOLO（三区/通道档位） -->
  <div class="ai-shell">
    <!-- ═══ 左栏：会话历史（豆包式） ═══ -->
    <aside class="conv-side" :class="{ collapsed: sideCollapsed }">
      <div class="side-top">
        <el-button type="primary" icon="el-icon-plus" class="new-chat-btn" @click="newChat">新建会话</el-button>
        <el-input v-model="searchKw" size="mini" prefix-icon="el-icon-search"
                  placeholder="搜索会话" class="side-search" clearable />
      </div>
      <div class="conv-list">
        <div v-for="c in filteredConversations" :key="c.id"
             class="conv-item" :class="{ active: c.id === activeId }"
             @click="switchConv(c.id)">
          <div class="conv-title">{{ c.title || '（空会话）' }}</div>
          <div class="conv-meta">
            <el-tag size="mini" :type="channelTagType(c.channel)">{{ channelLabel(c.channel) }}</el-tag>
            <span class="conv-time">{{ fmtTime(c.updatedAt) }}</span>
            <i class="el-icon-delete conv-del" @click.stop="deleteConv(c.id)"></i>
          </div>
        </div>
        <div v-if="!filteredConversations.length" class="conv-empty">暂无会话</div>
      </div>
      <div class="side-foot">
        <i class="el-icon-cpu"></i> 引擎 Hermes · {{ engineModel }}
      </div>
    </aside>
    <div class="side-toggle" @click="sideCollapsed = !sideCollapsed">
      <i :class="sideCollapsed ? 'el-icon-d-arrow-right' : 'el-icon-d-arrow-left'"></i>
    </div>

    <!-- ═══ 中栏：对话区（WorkBuddy 式持续对话：需求→补充→执行→追问） ═══ -->
    <main class="chat-main">
      <div class="chat-head">
        <b class="chat-title">{{ activeConv.title || '新会话' }}</b>
        <el-tag size="mini" :type="channelTagType(channel)">{{ channelLabel(channel) }}</el-tag>
        <el-tag v-if="sessionId" size="mini" type="info">记忆 {{ sessionId.slice(-6) }}</el-tag>
        <span class="spacer"></span>
        <el-tooltip content="朗读 AI 回复" placement="bottom">
          <el-button size="mini" :type="ttsOn ? 'primary' : 'text'" icon="el-icon-video-play"
                     @click="ttsOn = !ttsOn">{{ ttsOn ? '朗读中' : '朗读' }}</el-button>
        </el-tooltip>
        <el-button size="mini" icon="el-icon-delete" @click="clearHistory">清空当前会话</el-button>
      </div>

      <div ref="msgList" class="msg-list" @dragover.prevent="dragOver = true"
           @dragleave.prevent="dragOver = false" @drop.prevent="onDrop">
        <div v-if="!activeConv.messages.length" class="chat-empty">
          <i class="el-icon-chat-dot-round"></i>
          <p class="empty-title">{{ channelLabel(channel) }}通道 · 想问点什么？</p>
          <div class="sug-grid">
            <div v-for="s in suggestions" :key="s.t" class="sug-card" @click="quick(s.t)">
              <i :class="s.icon"></i>
              <div class="sug-t">{{ s.t }}</div>
              <div class="sug-d">{{ s.d }}</div>
            </div>
          </div>
        </div>
        <template v-for="(m, idx) in activeConv.messages">
          <div :key="idx" class="msg-row" :class="m.role">
            <div class="msg-avatar"><i :class="m.role === 'user' ? 'el-icon-user' : 'el-icon-cpu'"></i></div>
            <div class="msg-bubble">
              <div v-if="m.image" class="msg-image"><img :src="m.image" alt="附带图片" /></div>
              <div class="msg-text">{{ m.text }}</div>
              <div class="msg-meta" v-if="m.meta || m.role === 'ai'">
                <span v-if="m.meta">{{ m.meta }}</span>
                <span class="spacer"></span>
                <el-button v-if="m.role === 'ai'" type="text" size="mini" icon="el-icon-document-copy"
                           @click="copyText(m.text)">复制</el-button>
                <el-button v-if="m.role === 'ai' && idx === activeConv.messages.length - 1 && !thinking"
                           type="text" size="mini" icon="el-icon-refresh"
                           @click="regenerate(idx)">重新生成</el-button>
                <el-button v-if="m.role === 'ai'" type="text" size="mini" icon="el-icon-video-play"
                           @click="speak(m.text)">朗读</el-button>
              </div>
            </div>
          </div>
        </template>
        <div v-if="thinking" class="msg-row ai">
          <div class="msg-avatar"><i class="el-icon-cpu"></i></div>
          <div class="msg-bubble thinking">
            <span class="phase-dot"></span>{{ phaseText }}
          </div>
        </div>
      </div>

      <div class="chat-toolbar">
        <el-radio-group v-model="channel" size="mini">
          <el-radio-button label="general">通用</el-radio-button>
          <el-radio-button label="knowledge">知识</el-radio-button>
          <el-radio-button label="data">数据</el-radio-button>
        </el-radio-group>
        <el-radio-group v-model="mode" size="mini">
          <el-radio-button label="readonly">只读</el-radio-button>
          <el-radio-button label="assistant">助手</el-radio-button>
          <el-radio-button label="hands">动手</el-radio-button>
        </el-radio-group>
        <span class="mode-hint">{{ modeHint }}</span>
        <span class="spacer"></span>
        <el-upload action="" :auto-upload="false" :show-file-list="false" accept="image/png,image/jpeg"
                   :on-change="onPickImage" class="img-upload">
          <el-button size="mini" icon="el-icon-picture-outline">传图</el-button>
        </el-upload>
      </div>

      <div class="chat-input" :class="{ dragging: dragOver }"
           @dragover.prevent="dragOver = true" @dragleave.prevent="dragOver = false"
           @drop.prevent="onDrop">
        <div v-if="imagePreview" class="img-chip">
          <img :src="imagePreview" alt="待发送图片" />
          <i class="el-icon-close" @click="removeImage"></i>
        </div>
        <el-input v-model="draft" ref="inputBox" type="textarea" :rows="2" resize="none"
                  :placeholder="listening ? '正在聆听…请说话' : (dragOver ? '松开即可添加图片' : '输入问题，Enter 发送（Shift+Enter 换行）；可粘贴/拖入/上传图片')"
                  @keydown.enter.native="onEnter" :disabled="thinking" />
        <div class="input-btns">
          <el-button v-if="speechSupported" size="medium" :type="listening ? 'danger' : 'default'"
                     icon="el-icon-microphone" :aria-label="listening ? '停止语音输入' : '开始语音输入'"
                     @click="toggleMic">{{ listening ? '停止' : '语音' }}</el-button>
          <el-button v-if="thinking" size="medium" type="danger" icon="el-icon-video-pause"
                     @click="stopGen">停止</el-button>
          <el-button v-else type="primary" icon="el-icon-s-promotion" @click="send" class="send-btn">发送</el-button>
        </div>
      </div>
    </main>
  </div>
</template>

<script>
import http, { showError } from '@/api/request'

const STORE_KEY = 'protech:ai:conversations'
const SESSION_KEY = 'protech:ai:activeConv'

export default {
  name: 'AiChat',
  data() {
    return {
      conversations: [],   // 会话列表（localStorage 持久化）
      activeId: null,
      searchKw: '',
      sideCollapsed: false,
      draft: '',
      thinking: false,
      phaseText: '正在分析…',
      phaseTimer: null,
      httpAbort: null,     // WorkBuddy 式中断
      channel: 'general',  // 三通道：通用/知识/数据
      mode: 'readonly',    // P5 手：只读/助手/动手
      sessionId: null,     // P1：hermes 会话 id（记忆续聊）
      imagePreview: null,  // P2：待发送图片
      imageBase64: null,
      ttsOn: false,        // P4：朗读开关
      listening: false,    // P3：语音识别中
      speechSupported: false,
      recognition: null,
      dragOver: false,
      engineModel: ''
    }
  },
  computed: {
    activeConv() {
      const found = this.conversations.find(c => c.id === this.activeId)
      return found || { title: '', messages: [], sessionId: null, channel: this.channel, id: null, createdAt: 0, updatedAt: 0 }
    },
    filteredConversations() {
      const kw = (this.searchKw || '').trim().toLowerCase()
      const list = [...this.conversations].sort((a, b) => b.updatedAt - a.updatedAt)
      if (!kw) return list
      return list.filter(c => (c.title || '').toLowerCase().includes(kw)
        || c.messages.some(m => (m.text || '').toLowerCase().includes(kw)))
    },
    suggestions() {
      const map = {
        general: [
          { t: '一句话介绍你能做什么', icon: 'el-icon-cpu', d: '了解 AI 助手能力边界' },
          { t: '九板看板的红灯升级规则是什么？', icon: 'el-icon-s-data', d: '经营看板机制解读' },
          { t: '帮我梳理项目立项到验收的全流程', icon: 'el-icon-s-management', d: '业务流程顾问' }
        ],
        knowledge: [
          { t: '合同用印后多久必须建档？超期会怎样？', icon: 'el-icon-s-order', d: 'BR-02 卡点' },
          { t: 'ECO 变更需要附什么材料？', icon: 'el-icon-s-open', d: 'BR-09 旧料处置' },
          { t: '哪些角色能看到物料成本价？', icon: 'el-icon-s-check', d: 'BR-06 价格口径' }
        ],
        data: [
          { t: '交付及时率的口径是什么？低于目标怎么改善？', icon: 'el-icon-s-finance', d: '指标目录解读' },
          { t: '盘点差异率指标怎么看？', icon: 'el-icon-box', d: '库房指标解读' },
          { t: '8D 开放数指标的目标值是多少？', icon: 'el-icon-s-check', d: '质量指标' }
        ]
      }
      return map[this.channel] || map.general
    },
    modeHint() {
      return {
        readonly: '只读：仅问答与检索，不动系统',
        assistant: '助手：可用技能/待办（文生图等）',
        hands: '动手：agent 可执行文件/终端操作（需管理员启用且当前用户在 handsOperators 白名单，未授权自动降级为助手）'
      }[this.mode]
    }
  },
  watch: {
    conversations: {
      deep: true,
      handler() { this.persist() }
    }
  },
  methods: {
    /* ---------- 会话管理（豆包式） ---------- */
    newChat() {
      this.activeId = null
      this.sessionId = null
      this.searchKw = ''
      this.$refs.inputBox && this.$refs.inputBox.focus()
    },
    switchConv(id) {
      const c = this.conversations.find(x => x.id === id)
      if (!c) return
      this.activeId = id
      this.sessionId = c.sessionId || null
      this.channel = c.channel || 'general'
      this.removeImage()
      this.scrollBottom()
    },
    deleteConv(id) {
      this.conversations = this.conversations.filter(c => c.id !== id)
      if (this.activeId === id) this.newChat()
    },
    clearHistory() {
      const c = this.conversations.find(x => x.id === this.activeId)
      if (c) {
        c.messages = []
        c.sessionId = null
        c.updatedAt = Date.now()
      }
      this.sessionId = null
      this.persist()
    },
    ensureConv() {
      let c = this.conversations.find(x => x.id === this.activeId)
      if (!c) {
        c = {
          id: 'c' + Date.now(),
          title: '',
          createdAt: Date.now(),
          updatedAt: Date.now(),
          channel: this.channel,
          sessionId: null,
          messages: []
        }
        this.conversations.push(c)
        this.activeId = c.id
      }
      c.channel = this.channel
      return c
    },
    persist() {
      try {
        localStorage.setItem(STORE_KEY, JSON.stringify(this.conversations))
        localStorage.setItem(SESSION_KEY, this.activeId || '')
      } catch (ignored) { /* 容量超限静默（会话仍在本轮可用） */ }
    },
    restore() {
      try {
        this.conversations = JSON.parse(localStorage.getItem(STORE_KEY) || '[]')
        this.activeId = localStorage.getItem(SESSION_KEY) || null
        if (this.activeConv.sessionId) this.sessionId = this.activeConv.sessionId
        this.channel = this.activeConv.channel || 'general'
      } catch (ignored) {
        this.conversations = []
      }
    },
    fmtTime(ts) {
      const d = new Date(ts)
      const today = new Date().toDateString() === d.toDateString()
      return today
        ? d.toTimeString().slice(0, 5)
        : (d.getMonth() + 1) + '/' + d.getDate()
    },
    channelLabel(ch) {
      return { general: '通用', knowledge: '知识', data: '数据' }[ch] || '通用'
    },
    channelTagType(ch) {
      return { general: 'primary', knowledge: 'success', data: 'warning' }[ch] || 'info'
    },

    /* ---------- 发送（WorkBuddy 式：执行阶段说明 + 可中断） ---------- */
    quick(text) { this.draft = text; this.send() },
    onEnter(e) {
      if (e.shiftKey) return
      e.preventDefault()
      this.send()
    },
    stopGen() {
      if (this.httpAbort) this.httpAbort.abort() // WorkBuddy 式中断：请求取消，可补充后重发
      this.thinking = false
      this.clearPhase()
    },
    startPhase() {
      // R29-UI：prefers-reduced-motion 用户豁免阶段轮换（前庭安全，WCAG 2.3.3）——固定单文案
      if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
        this.phaseText = '正在处理…'
        return
      }
      const phases = ['正在分析需求…', 'Hermes 正在推理…', '正在整合结论…', '即将完成…']
      let i = 0
      this.phaseText = phases[0]
      this.phaseTimer = setInterval(() => {
        i = Math.min(i + 1, phases.length - 1)
        this.phaseText = phases[i]
      }, 8000)
    },
    clearPhase() {
      if (this.phaseTimer) clearInterval(this.phaseTimer)
      this.phaseTimer = null
    },
    send() {
      const text = this.draft.trim()
      const hasImage = !!this.imageBase64
      if ((!text && !hasImage) || this.thinking) return
      const sentImage = this.imagePreview
      const conv = this.ensureConv()
      if (!conv.title) conv.title = (text || '图片理解').slice(0, 20)
      conv.messages.push({ role: 'user', text: text || '（请分析这张图片）', image: sentImage })
      const payloadBody = {
        question: text || '请分析这张图片',
        history: this.recentHistory(),
        mode: this.mode,
        channel: this.channel
      }
      if (this.sessionId) payloadBody.sessionId = this.sessionId
      if (hasImage) payloadBody.imageBase64 = this.imageBase64
      this.removeImage()
      conv.updatedAt = Date.now()
      this.draft = ''
      this.thinking = true
      this.startPhase()
      this.scrollBottom()

      // WorkBuddy 式中断：AbortController
      this.httpAbort = new AbortController()
      http.post('/ai/chat', payloadBody, { signal: this.httpAbort.signal }).then(body => {
        this.thinking = false
        this.clearPhase()
        const d = body.data
        if (d.sessionId) {
          this.sessionId = d.sessionId
          conv.sessionId = d.sessionId
        }
        if (d.status === 'SUCCESS') {
          const data = d.data || {}
          const answer = data.text || data.reply || data.analysis || JSON.stringify(data)
          this.typeIn(conv, {
            role: 'ai',
            text: answer,
            meta: `${d.engine || 'hermes'} · tokens ${d.usageTokens || '—'} · ${d.agentDurationMs || '—'}ms · 置信度 ${d.confidence != null ? d.confidence : '—'}`
          })
          if (this.ttsOn) this.speak(answer)
        } else {
          conv.messages.push({ role: 'ai', text: 'AI 服务暂时不可用（已降级）：' + (d.reason || '未知原因') })
        }
        conv.updatedAt = Date.now()
        this.scrollBottom()
      }).catch(err => {
        this.thinking = false
        this.clearPhase()
        if (err && err.code === 'ECONNABORTED') {
          conv.messages.push({ role: 'ai', text: '（已中断。可补充说明后重新发送，会话上下文保留。）' })
        } else {
          conv.messages.push({ role: 'ai', text: '请求失败：' + (err && err.message ? err.message : '网络异常') })
        }
        this.scrollBottom()
      })
    },
    // 豆包式逐字显示（模拟流式）
    typeIn(conv, msg) {
      const full = msg.text
      const m = { role: 'ai', text: '', meta: msg.meta }
      conv.messages.push(m)
      // R29-UI：prefers-reduced-motion 豁免逐字显示（直接呈现全文）
      if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
        m.text = full
        this.scrollBottom()
        return
      }
      let i = 0
      const step = Math.max(2, Math.ceil(full.length / 60))
      const timer = setInterval(() => {
        i = Math.min(i + step, full.length)
        m.text = full.slice(0, i)
        this.scrollBottom()
        if (i >= full.length) clearInterval(timer)
      }, 24)
    },
    regenerate(idx) {
      const conv = this.activeConv
      const lastUserIdx = [...conv.messages.slice(0, idx)].map((m, i) => m.role === 'user' ? i : -1)
        .filter(i => i >= 0).pop()
      if (lastUserIdx == null) return
      const lastUser = conv.messages[lastUserIdx]
      conv.messages = conv.messages.slice(0, lastUserIdx)
      this.draft = lastUser.text
      this.send()
    },
    copyText(text) {
      if (navigator.clipboard) {
        navigator.clipboard.writeText(text).then(() => this.$message.success('已复制'))
      } else {
        const ta = document.createElement('textarea')
        ta.value = text
        document.body.appendChild(ta)
        ta.select()
        document.execCommand('copy')
        document.body.removeChild(ta)
        this.$message.success('已复制')
      }
    },
    recentHistory() {
      const conv = this.activeConv
      return conv.messages.slice(-6).map(m => ({
        role: m.role === 'user' ? 'USER' : 'AI',
        text: (m.text || '').slice(0, 400)
      }))
    },
    scrollBottom() {
      this.$nextTick(() => {
        const el = this.$refs.msgList
        if (el) el.scrollTop = el.scrollHeight
      })
    },

    /* ---------- P2 眼睛：图片（上传/粘贴/拖拽） ---------- */
    onPickImage(file) { this.acceptImage(file.raw) },
    onDrop(e) {
      this.dragOver = false
      const files = (e.dataTransfer || {}).files || []
      const img = [...files].find(f => /^image\/(png|jpe?g)$/.test(f.type))
      if (img) this.acceptImage(img)
    },
    onPaste(e) {
      const items = (e.clipboardData || {}).items || []
      for (const it of items) {
        if (it.type && it.type.startsWith('image/')) {
          this.acceptImage(it.getAsFile())
          e.preventDefault()
          break
        }
      }
    },
    acceptImage(raw) {
      if (!raw || !/^image\/(png|jpe?g)$/.test(raw.type)) {
        this.$message.warning('仅支持 PNG/JPG 图片')
        return
      }
      if (raw.size > 4 * 1024 * 1024) {
        this.$message.warning('图片超过 4MB，请压缩后重试')
        return
      }
      const reader = new FileReader()
      reader.onload = e => {
        this.imagePreview = e.target.result
        this.imageBase64 = e.target.result
        this.$message.success('图片已就绪，随下一条消息发送')
      }
      reader.readAsDataURL(raw)
    },
    removeImage() {
      this.imagePreview = null
      this.imageBase64 = null
    },

    /* ---------- P3 耳朵：Web Speech ---------- */
    toggleMic() {
      if (this.listening) {
        this.recognition.stop()
        return
      }
      const SR = window.SpeechRecognition || window.webkitSpeechRecognition
      if (!SR) {
        this.$message.warning('当前浏览器不支持语音识别（请用 Chrome/Edge）')
        return
      }
      this.recognition = new SR()
      this.recognition.lang = 'zh-CN'
      this.recognition.interimResults = true
      this.recognition.continuous = false
      this.recognition.onresult = e => {
        let text = ''
        for (const res of e.results) text += res[0].transcript
        this.draft = text
        if (e.results[e.results.length - 1].isFinal) this.listening = false
      }
      this.recognition.onend = () => { this.listening = false }
      this.recognition.onerror = () => { this.listening = false }
      this.listening = true
      this.recognition.start()
    },

    /* ---------- P4 嘴巴：TTS ---------- */
    speak(text) {
      if (!('speechSynthesis' in window)) return
      window.speechSynthesis.cancel()
      const utter = new SpeechSynthesisUtterance(text.slice(0, 500))
      utter.lang = 'zh-CN'
      utter.rate = 1.05
      window.speechSynthesis.speak(utter)
    }
  },
  mounted() {
    this.restore()
    http.get('/ai/agent/config').then(body => {
      this.engineModel = body.data.model || ''
    }).catch(() => {})
    window.addEventListener('paste', this.onPaste)
    this.speechSupported = !!(window.SpeechRecognition || window.webkitSpeechRecognition)
  },
  beforeDestroy() {
    window.removeEventListener('paste', this.onPaste)
    if (this.recognition) this.recognition.stop()
    window.speechSynthesis && window.speechSynthesis.cancel()
    this.clearPhase()
  }
}
</script>

<style scoped>
/* R42：原写法 var(--bg-1, #f5f6f8) —— --bg-1 不是本系统的令牌（全站唯一一处未定义令牌），
   所以明暗两态都落到写死的浅色回退值，暗色下整页是亮的。改接 --bg。 */
.ai-shell { display: flex; height: calc(100vh - 56px); background: var(--bg, #f5f6f8); overflow: hidden; }

/* ═══ 左栏 ═══ */
.conv-side { width: 250px; flex-shrink: 0; background: var(--sidebar-bg, #1f2430); color: var(--sidebar-ink, #dfe3ea);
  display: flex; flex-direction: column; transition: width 180ms ease; overflow: hidden; }
.conv-side.collapsed { width: 0; }
.side-top { padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.new-chat-btn { width: 100%; }
.side-search >>> .el-input__inner { background: rgba(255,255,255,.06); border-color: rgba(255,255,255,.12); color: var(--sidebar-ink, #dfe3ea); }
.conv-list { flex: 1; overflow-y: auto; padding: 4px 8px; }
.conv-item { padding: 8px 10px; border-radius: var(--r-2, 6px); cursor: pointer; margin-bottom: 4px; }
.conv-item:hover { background: rgba(255,255,255,.08); }
.conv-item.active { background: var(--sidebar-on, #2f3542); }
.conv-title { font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.conv-meta { display: flex; align-items: center; gap: 6px; margin-top: 4px; }
.conv-time { font-size: 11px; color: var(--sidebar-ink-2, #8b93a3); }
.conv-del { margin-left: auto; color: var(--sidebar-ink-2, #8b93a3); opacity: 0; }
.conv-item:hover .conv-del { opacity: 1; }
.conv-del:hover { color: var(--danger-ink, #f56c6c); }
.conv-empty { text-align: center; color: var(--sidebar-ink-2, #8b93a3); font-size: 12px; padding: 20px 0; }
.side-foot { padding: 10px 12px; font-size: 11px; color: var(--sidebar-ink-2, #8b93a3);
  border-top: 1px solid rgba(255,255,255,.08); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.side-toggle { width: 16px; background: var(--surface, #fff); border-right: 1px solid var(--line-2);
  display: flex; align-items: center; justify-content: center; cursor: pointer; color: var(--ink-2); }

/* ═══ 中栏 ═══ */
.chat-main { flex: 1; display: flex; flex-direction: column; min-width: 0; }
.chat-head { height: 48px; display: flex; align-items: center; gap: 10px; padding: 0 16px;
  background: var(--surface, #fff); border-bottom: 1px solid var(--line-2); }
.chat-title { font-size: 14px; max-width: 320px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.chat-head .spacer { flex: 1; }
.msg-list { flex: 1; overflow-y: auto; padding: 18px 24px; }
.chat-empty { text-align: center; color: var(--ink-2); padding: 60px 0 20px; }
.chat-empty i { font-size: 56px; color: var(--accent, #2563eb); }
.empty-title { font-size: 16px; color: var(--ink); margin: 12px 0 20px; }
.sug-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px; max-width: 720px; margin: 0 auto; }
.sug-card { background: var(--surface, #fff); border: 1px solid var(--line-2); border-radius: var(--r-3, 8px);
  padding: 14px; cursor: pointer; text-align: left; transition: border-color 120ms; }
.sug-card:hover { border-color: var(--accent, #2563eb); }
.sug-card i { font-size: 20px; color: var(--accent, #2563eb); }
.sug-t { font-size: 13px; color: var(--ink); margin-top: 8px; }
.sug-d { font-size: 12px; color: var(--ink-2); margin-top: 4px; }
.msg-row { display: flex; gap: 10px; margin-bottom: 16px; }
.msg-row.user { flex-direction: row-reverse; }
.msg-avatar { width: 32px; height: 32px; border-radius: var(--r-2, 6px); background: var(--sidebar-on, #eef1f6);
  display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.msg-row.user .msg-avatar { background: var(--accent, #2563eb); color: #fff; }
.msg-bubble { max-width: 72%; background: var(--surface, #fff); border: 1px solid var(--line-2);
  border-radius: var(--r-3, 8px); padding: 10px 14px; }
.msg-row.user .msg-bubble { background: var(--accent, #2563eb); border-color: transparent; }
.msg-image img { max-width: 260px; max-height: 180px; border-radius: 6px; margin-bottom: 8px; display: block; }
.msg-text { white-space: pre-wrap; word-break: break-word; font-size: 14px; line-height: 1.65; }
.msg-row.user .msg-text { color: #fff; }
.msg-meta { font-size: 11px; color: var(--ink-2); margin-top: 8px; display: flex; align-items: center; gap: 4px; }
.msg-row.user .msg-meta { color: rgba(255,255,255,.7); }
.msg-meta .spacer { flex: 1; }
.msg-bubble.thinking { color: var(--ink-2); font-size: 13px; }
.phase-dot { display: inline-block; width: 8px; height: 8px; border-radius: 50%; background: var(--accent, #2563eb);
  margin-right: 8px; animation: pulse 1.2s infinite; }
@keyframes pulse { 0%,100% { opacity: .3 } 50% { opacity: 1 } }

/* ═══ 工具条与输入区 ═══ */
.chat-toolbar { border-top: 1px solid var(--line-2); padding: 8px 16px 0; display: flex; align-items: center; gap: 12px;
  background: var(--surface, #fff); }
.mode-hint { font-size: 12px; color: var(--ink-2); }
.chat-toolbar .spacer { flex: 1; }
.img-upload { display: inline-block; }
.chat-input { border-top: 1px solid var(--line-2); padding: 12px 16px; display: flex; gap: 10px; align-items: flex-end;
  background: var(--surface, #fff); }
.chat-input.dragging { outline: 2px dashed var(--accent, #2563eb); outline-offset: -4px; }
.img-chip { position: relative; width: 72px; height: 72px; border: 1px solid var(--line-2); border-radius: 6px; overflow: hidden; flex-shrink: 0; }
.img-chip img { width: 100%; height: 100%; object-fit: cover; }
.img-chip .el-icon-close { position: absolute; top: 2px; right: 2px; background: rgba(0,0,0,.55); color: #fff;
  border-radius: 50%; width: 18px; height: 18px; line-height: 18px; text-align: center; cursor: pointer; font-size: 12px; }
.chat-input >>> .el-textarea__inner { font-family: inherit; }
.input-btns { display: flex; gap: 8px; }
.send-btn { height: 54px; min-width: 76px; }
.muted { color: var(--ink-2); font-size: 12px; }
</style>
