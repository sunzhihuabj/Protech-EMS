<template>
  <!-- AI 对话工作台（V26 + 四感官：记忆/眼/耳/嘴/手） -->
  <div class="pl-page ai-chat-page">
    <el-card shadow="never" :body-style="{ padding: 0 }" class="chat-card">
      <div slot="header" class="chat-head">
        <b>AI 助手</b>
        <el-tag v-if="sessionId" size="mini" type="info" class="sess-tag">
          会话 {{ sessionId.slice(-8) }}（记忆续聊中）
        </el-tag>
        <span class="chat-engine">{{ engineModel }}</span>
        <span class="spacer"></span>
        <el-tooltip content="朗读 AI 回复" placement="top">
          <el-button size="mini" :type="ttsOn ? 'primary' : 'default'" icon="el-icon-video-play"
                     @click="ttsOn = !ttsOn">{{ ttsOn ? '朗读开' : '朗读关' }}</el-button>
        </el-tooltip>
        <el-button size="mini" icon="el-icon-delete" @click="clearHistory">清空</el-button>
      </div>

      <div ref="msgList" class="msg-list">
        <div v-if="messages.length === 0" class="chat-empty">
          <i class="el-icon-chat-dot-round"></i>
          <p>向 AI 助手提问（支持图片理解 📷 / 语音输入 🎤），例如：</p>
          <ul>
            <li @click="quick('合同备案需要哪些要素？')">合同备案需要哪些要素？</li>
            <li @click="quick('库存台账和缓存不一致时系统怎么处理？')">库存与缓存不一致怎么处理？</li>
            <li @click="quick('九板看板的红灯升级规则是什么？')">九板红灯升级规则？</li>
          </ul>
        </div>
        <div v-for="(m, idx) in messages" :key="idx" class="msg-row" :class="m.role">
          <div class="msg-avatar"><i :class="m.role === 'user' ? 'el-icon-user' : 'el-icon-cpu'"></i></div>
          <div class="msg-bubble">
            <div v-if="m.image" class="msg-image"><img :src="m.image" alt="附带图片" /></div>
            <div class="msg-text">{{ m.text }}</div>
            <div class="msg-meta">
              <span v-if="m.meta">{{ m.meta }}</span>
              <el-button v-if="m.role === 'ai' && m.text" type="text" size="mini" class="tts-btn"
                         icon="el-icon-video-play" @click="speak(m.text)">朗读</el-button>
            </div>
          </div>
        </div>
        <div v-if="thinking" class="msg-row ai">
          <div class="msg-avatar"><i class="el-icon-cpu"></i></div>
          <div class="msg-bubble thinking">
            {{ imagePreview ? 'Hermes 正在看图…' : 'Hermes 正在思考…' }}（本地模型约 10~30 秒）
          </div>
        </div>
      </div>

      <div class="chat-toolbar">
        <el-radio-group v-model="channel" size="mini" style="margin-right:8px">
          <el-radio-button label="general">通用</el-radio-button>
          <el-radio-button label="knowledge">知识</el-radio-button>
          <el-radio-button label="data">数据</el-radio-button>
        </el-radio-group>
        <el-radio-group v-model="mode" size="mini">
          <el-radio-button label="readonly">只读</el-radio-button>
          <el-radio-button label="assistant">助手</el-radio-button>
          <el-radio-button label="hands">
            动手 <i class="el-icon-warning" title="agent 可执行文件/终端操作，需管理员在面板启用 allowHands"></i>
          </el-radio-button>
        </el-radio-group>
        <span class="mode-hint">{{ modeHint }}</span>
        <span class="spacer"></span>
        <el-upload action="" :auto-upload="false" :show-file-list="false" accept="image/png,image/jpeg"
                   :on-change="onPickImage" class="img-upload">
          <el-button size="mini" icon="el-icon-picture-outline">传图</el-button>
        </el-upload>
      </div>

      <div class="chat-input">
        <div v-if="imagePreview" class="img-chip">
          <img :src="imagePreview" alt="待发送图片" />
          <i class="el-icon-close" @click="removeImage"></i>
        </div>
        <el-input v-model="draft" type="textarea" :rows="2" resize="none"
                  :placeholder="listening ? '正在聆听…请说话' : '输入问题，Enter 发送（Shift+Enter 换行）；可粘贴或上传图片'"
                  @keydown.enter.native="onEnter" :disabled="thinking" />
        <div class="input-btns">
          <el-button v-if="speechSupported" size="medium" :type="listening ? 'danger' : 'default'"
                     :icon="listening ? 'el-icon-microphone' : 'el-icon-microphone'" @click="toggleMic">
            {{ listening ? '停止' : '🎤' }}
          </el-button>
          <el-button type="primary" :loading="thinking" @click="send" class="send-btn">发送</el-button>
        </div>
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
      engineModel: '',
      sessionId: null,          // P1：hermes 会话 id（记忆续聊）
      mode: 'readonly',         // P5：只读/助手/动手
      imagePreview: null,       // P2：待发送图片预览（dataURI）
      imageBase64: null,        // P2：随消息发送
      ttsOn: false,             // P4：全局朗读开关
      listening: false,         // P3：语音识别中
      channel: 'general',       // 通道：general 通用 / knowledge 业务规则 / data ChatBI 指标
      speechSupported: false,
      recognition: null
    }
  },
  computed: {
    modeHint() {
      return {
        readonly: '只读：仅问答与检索，不动系统',
        assistant: '助手：可用技能/待办（文生图等）',
        hands: '动手：agent 可执行文件/终端操作（需管理员授权）'
      }[this.mode]
    }
  },
  methods: {
    /* ---------- P1 会话记忆 ---------- */
    clearHistory() {
      this.messages = []
      this.sessionId = null
      this.removeImage()
    },

    /* ---------- P2 眼睛：图片选择/粘贴 ---------- */
    onPickImage(file) {
      this.acceptImage(file.raw)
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
      }
      reader.readAsDataURL(raw)
    },
    removeImage() {
      this.imagePreview = null
      this.imageBase64 = null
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

    /* ---------- P3 耳朵：Web Speech 语音识别 ---------- */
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
        if (e.results[e.results.length - 1].isFinal) {
          this.listening = false
        }
      }
      this.recognition.onend = () => { this.listening = false }
      this.recognition.onerror = () => { this.listening = false }
      this.listening = true
      this.recognition.start()
    },

    /* ---------- P4 嘴巴：TTS 朗读 ---------- */
    speak(text) {
      if (!('speechSynthesis' in window)) {
        this.$message.warning('当前浏览器不支持语音合成')
        return
      }
      window.speechSynthesis.cancel()
      const utter = new SpeechSynthesisUtterance(text.slice(0, 500))
      utter.lang = 'zh-CN'
      utter.rate = 1.05
      window.speechSynthesis.speak(utter)
    },

    /* ---------- 发送（含 P1 sessionId / P2 imageBase64 / P5 mode） ---------- */
    send() {
      const text = this.draft.trim()
      const hasImage = !!this.imageBase64
      if ((!text && !hasImage) || this.thinking) return
      const sentImage = this.imagePreview
      this.draft = ''
      this.messages.push({ role: 'user', text: text || '（请分析这张图片）', image: sentImage })
      const payloadBody = { question: text || '请分析这张图片', history: this.recentHistory(), mode: this.mode, channel: this.channel }
      if (this.sessionId) payloadBody.sessionId = this.sessionId
      if (hasImage) payloadBody.imageBase64 = this.imageBase64
      this.removeImage()
      this.thinking = true
      this.scrollBottom()

      this.$http.post('/ai/chat', payloadBody).then(body => {
        this.thinking = false
        const d = body.data
        if (d.sessionId) this.sessionId = d.sessionId // P1：锁定会话续聊
        if (d.status === 'SUCCESS') {
          const data = d.data || {}
          const answer = data.text || data.reply || data.analysis || JSON.stringify(data)
          this.messages.push({
            role: 'ai', text: answer,
            meta: `${d.engine || 'hermes'} · tokens ${d.usageTokens || '—'} · ${d.agentDurationMs || '—'}ms · 置信度 ${d.confidence != null ? d.confidence : '—'}`
          })
          if (this.ttsOn) this.speak(answer)
        } else {
          this.messages.push({ role: 'ai', text: 'AI 服务暂时不可用（已降级）：' + (d.reason || '未知原因') })
        }
        this.scrollBottom()
      }).catch(err => {
        this.thinking = false
        this.messages.push({ role: 'ai', text: '请求失败：' + (err && err.message ? err.message : '网络异常') })
        this.scrollBottom()
      })
    },
    recentHistory() {
      return this.messages.slice(-6).map(m => ({
        role: m.role === 'user' ? 'USER' : 'AI',
        text: (m.text || '').slice(0, 400)
      }))
    },

    quick(text) {
      this.draft = text
      this.send()
    },
    onEnter(e) {
      if (e.shiftKey) return
      e.preventDefault()
      this.send()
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
    window.addEventListener('paste', this.onPaste)
    this.speechSupported = !!(window.SpeechRecognition || window.webkitSpeechRecognition)
  },
  beforeDestroy() {
    window.removeEventListener('paste', this.onPaste)
    if (this.recognition) this.recognition.stop()
    window.speechSynthesis && window.speechSynthesis.cancel()
  }
}
</script>

<style scoped>
.ai-chat-page { height: calc(100vh - 120px); display: flex; }
.chat-card { flex: 1; display: flex; flex-direction: column; }
.chat-card >>> .el-card__body { flex: 1; display: flex; flex-direction: column; padding: 0; min-height: 0; }
.chat-head { display: flex; align-items: center; gap: 10px; }
.chat-engine { font-size: 12px; color: var(--ink-2); }
.chat-head .spacer { flex: 1; }
.sess-tag { font-family: var(--mono, monospace); }
.msg-list { flex: 1; overflow-y: auto; padding: 16px; background: var(--bg-1, #fafafa); }
.chat-empty { text-align: center; color: var(--ink-2); padding: 40px 0; }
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
.msg-image img { max-width: 260px; max-height: 180px; border-radius: 6px; margin-bottom: 8px; display: block; }
.msg-text { white-space: pre-wrap; word-break: break-word; font-size: 14px; line-height: 1.6; }
.msg-row.user .msg-text { color: #fff; }
.msg-meta { font-size: 11px; color: var(--ink-2); margin-top: 6px; display: flex; align-items: center; gap: 8px; }
.msg-row.user .msg-meta { color: rgba(255, 255, 255, 0.7); }
.tts-btn { padding: 0; }
.msg-bubble.thinking { color: var(--ink-2); font-size: 13px; }
.chat-toolbar { border-top: 1px solid var(--line-2); padding: 8px 16px 0; display: flex; align-items: center; gap: 12px; }
.mode-hint { font-size: 12px; color: var(--ink-2); }
.chat-toolbar .spacer { flex: 1; }
.img-upload { display: inline-block; }
.chat-input { border-top: 1px solid var(--line-2); padding: 12px 16px; display: flex; gap: 10px; align-items: flex-end; }
.img-chip { position: relative; width: 72px; height: 72px; border: 1px solid var(--line-2); border-radius: 6px; overflow: hidden; flex-shrink: 0; }
.img-chip img { width: 100%; height: 100%; object-fit: cover; }
.img-chip .el-icon-close { position: absolute; top: 2px; right: 2px; background: rgba(0,0,0,.55); color: #fff;
  border-radius: 50%; width: 18px; height: 18px; line-height: 18px; text-align: center; cursor: pointer; font-size: 12px; }
.chat-input >>> .el-textarea__inner { font-family: inherit; }
.input-btns { display: flex; gap: 8px; }
.send-btn { height: 54px; width: 76px; }
</style>
