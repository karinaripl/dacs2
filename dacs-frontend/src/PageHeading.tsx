import type { ReactNode } from 'react'

export function PageHeading({ title, description, action }: {
  title: ReactNode; description: string; action?: ReactNode; eyebrow?: string
}) {
  return <section className="page-heading-row">
    <div className="page-heading-copy"><h1>{title}</h1><p className="page-lead">{description}</p></div>
    {action && <div className="page-heading-actions">{action}</div>}
  </section>
}
