/**
 * 卡片组件：第二层组件，用来验证「多文件工程里的组件层级」也能被选中与写回。
 */
interface CardProps {
  /** 卡片标题（可被设计工具改写的文字节点）。 */
  readonly title: string
  /** 卡片说明（可被设计工具改写的文字节点）。 */
  readonly description: string
  /** 强调色，写进内联样式，方便验证样式写回。 */
  readonly accent: string
}

/**
 * 单张卡片。
 *
 * <p>圆角与内边距都用内联样式：设计工具改 `borderRadius` 时，写回的就是本文件里
 * 这段 JSX 的属性值，磁盘差异一目了然。</p>
 *
 * @param props 卡片属性。
 * @returns 卡片元素。
 */
export default function Card({title, description, accent}: CardProps) {
  return (
    <article
      className="card"
      style={{borderRadius: '16px', padding: '20px', borderColor: accent, borderWidth: '1px', borderStyle: 'solid'}}
    >
      <h2 className="card-title" style={{color: accent, fontSize: '18px'}}>
        {title}
      </h2>
      <p className="card-description" style={{color: '#cbd5e1', fontSize: '14px'}}>
        {description}
      </p>
    </article>
  )
}
