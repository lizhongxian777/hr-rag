<template>
  <div v-if="sources && sources.length" class="source-box">
    <el-collapse>
      <el-collapse-item name="sources">
        <template #title>
          <div class="source-title">
            <el-icon><Link /></el-icon>
            <span>{{ hasWeb ? '来源网页' : '溯源原文' }} {{ sources.length }} 条</span>
            <span class="hint">{{ hasWeb ? '点击标题打开原网页，内容非国家标准' : '点击展开，核对国标条文' }}</span>
          </div>
        </template>

        <div v-for="item in sources" :key="item.rankNo" class="source-item">
          <div class="source-head">
            <span class="rank">[{{ item.rankNo }}]</span>
            <a v-if="item.url" :href="item.url" target="_blank" rel="noopener noreferrer" class="doc-name link">
              {{ item.docTitle || item.url }}
              <el-icon class="link-icon"><TopRight /></el-icon>
            </a>
            <span v-else class="doc-name">{{ item.docTitle || '未命名文档' }}</span>
            <span v-if="item.docNo" class="doc-no">{{ item.docNo }}</span>
            <span v-if="!item.url" class="score">相关度 {{ formatScore(item.score) }}</span>
          </div>
          <div class="snippet">{{ item.snippet }}</div>
        </div>
      </el-collapse-item>
    </el-collapse>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { Link, TopRight } from '@element-plus/icons-vue'

const props = defineProps({
  sources: { type: Array, default: () => [] }
})

/** 联网热点模式的来源带 url，与国标模式的渲染方式区分 */
const hasWeb = computed(() => (props.sources || []).some((s) => s && s.url))

function formatScore(score) {
  if (score === null || score === undefined) return '-'
  const num = Number(score)
  // 重排得分通常在 0~1，融合得分为 RRF 小数，统一保留 3 位
  return num > 1 ? num.toFixed(2) : num.toFixed(3)
}
</script>

<style scoped>
.source-box {
  margin-top: 10px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: #fcfbf9;
  overflow: hidden;
}

.source-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-dark);
}

.source-title .hint {
  font-weight: 400;
  color: var(--ink-3);
  font-size: 12px;
}

.source-item {
  padding: 10px 12px;
  border-top: 1px dashed var(--line);
}

.source-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
}

.rank {
  color: var(--brand);
  font-weight: 700;
}

.doc-name {
  font-weight: 600;
}

.doc-name.link {
  color: var(--brand-dark);
  text-decoration: none;
  display: inline-flex;
  align-items: center;
  gap: 3px;
}

.doc-name.link:hover {
  text-decoration: underline;
}

.link-icon {
  font-size: 11px;
  color: var(--brand);
}

.doc-no {
  color: var(--ink-2);
  background: var(--brand-light);
  padding: 1px 6px;
  border-radius: 4px;
}

.score {
  margin-left: auto;
  color: var(--ink-3);
}

.snippet {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.75;
  color: var(--ink-2);
  white-space: pre-wrap;
  max-height: 180px;
  overflow-y: auto;
}
</style>
