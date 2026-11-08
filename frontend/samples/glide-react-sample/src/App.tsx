import {useState} from 'react'
import Card from './components/Card'

/**
 * 卡片项：标题与说明都是**可直接被改写**的文字节点（Glide 的文字编辑会落到 `src/App.tsx`）。
 */
interface CardItem {
  readonly id: string
  readonly title: string
  readonly description: string
  readonly accent: string
}

const INITIAL_CARDS: readonly CardItem[] = [
  {
    id: 'design',
    title: '设计同步',
    description: '把设计稿里的卡片间距一次性对齐到 24px 栅格。',
    accent: '#3b82f6'
  },
  {
    id: 'review',
    title: '评审留痕',
    description: '每次评审结论都能追溯到具体的提交与文件。',
    accent: '#10b981'
  }
]

/**
 * 样板工程的根组件。
 *
 * <p>故意保留三类「可编辑对象」，它们是阶段二验收 2/3 的操作素材：</p>
 * <ol>
 *   <li><b>可改文字</b>：标题与卡片文案（纯文本节点，写回后 `src/App.tsx` 出现差异）；</li>
 *   <li><b>可改样式</b>：根容器与卡片的 `borderRadius` 走内联样式（写回会改 JSX 的 style 值）；</li>
 *   <li><b>交互状态</b>：计数按钮与展开开关（证明它是真跑起来的应用，不是静态 HTML）。</li>
 * </ol>
 */
export default function App() {
  const [clickCount, setClickCount] = useState<number>(0)
  const [expanded, setExpanded] = useState<boolean>(true)

  return (
    <main
      className="app-shell"
      style={{borderRadius: '18px', padding: '32px', backgroundColor: '#0f172a'}}
    >
      <header className="app-header">
        <h1 className="app-title" style={{color: '#f8fafc', fontSize: '28px'}}>
          项目页面设计预览 · 样板工程
        </h1>
        <p className="app-subtitle" style={{color: '#94a3b8', fontSize: '15px'}}>
          这是一个真实的 Vite + React + TS 工程，用来验证「选中元素 → 改文字 → 写回源码」这条链路。
        </p>
      </header>

      <section className="toolbar">
        <button
          type="button"
          className="primary-button"
          style={{borderRadius: '12px'}}
          onClick={() => setClickCount((current) => current + 1)}
        >
          点我加一
        </button>
        <span className="counter-label" data-testid="click-count">
          已点击 {clickCount} 次
        </span>
        <button
          type="button"
          className="ghost-button"
          style={{borderRadius: '12px'}}
          onClick={() => setExpanded((current) => !current)}
        >
          {expanded ? '收起卡片' : '展开卡片'}
        </button>
      </section>

      {expanded ? (
        <section className="card-grid">
          {INITIAL_CARDS.map((item) => (
            <Card
              key={item.id}
              title={item.title}
              description={item.description}
              accent={item.accent}
            />
          ))}
        </section>
      ) : null}

      <footer className="app-footer" style={{color: '#64748b', fontSize: '13px'}}>
        编辑结果会写回本目录下的 src/App.tsx 与 src/components/Card.tsx。
      </footer>
    </main>
  )
}
