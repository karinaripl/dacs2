import type { ReactNode } from 'react'

export function PageHeading({ title, description, action, accentLastWord = false }: {
  title: ReactNode; description: string; action?: ReactNode; eyebrow?: string; accentLastWord?: boolean
}) {
  const split = accentLastWord && typeof title === 'string' ? title.lastIndexOf(' ') : -1
  const heading = split >= 0 && typeof title === 'string'
    ? <>{title.slice(0, split)} <span>{title.slice(split + 1)}</span></>
    : title
  return <section className="page-heading-row">
    <div className="page-heading-copy"><h1>{heading}</h1><p className="page-lead">{description}</p></div>
    {action && <div className="page-heading-actions">{action}</div>}
  </section>
}
