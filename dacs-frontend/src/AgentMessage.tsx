import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

/** Raw HTML stays disabled. Links use react-markdown's safe URL transform. */
export function AgentMessage({ content }: { content: string }) {
  return <div className="agent-markdown">
    <Markdown remarkPlugins={[remarkGfm]} components={{
      a: ({ children, href }) => <a href={href} target="_blank" rel="noopener noreferrer">{children}</a>,
      table: ({ children }) => <div className="markdown-table"><table>{children}</table></div>,
    }}>{content}</Markdown>
  </div>
}
