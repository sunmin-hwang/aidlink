import type { ReactNode } from "react";

export function FeedbackState({ title, description, children, error = false }: {
  title: string; description: string; children?: ReactNode; error?: boolean;
}) {
  return (
    <section className="feedback-state">
      <span className="feedback-symbol" aria-hidden="true">{error ? "!" : "↗"}</span>
      <div role={error ? "alert" : "status"}><h2>{title}</h2>{description && <p>{description}</p>}</div>
      {children && <div className="feedback-actions">{children}</div>}
    </section>
  );
}
