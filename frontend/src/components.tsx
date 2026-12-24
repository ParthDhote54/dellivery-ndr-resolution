import type { ReactNode } from 'react';

export function BrandMark({ light = false, subtitle }: { light?: boolean; subtitle?: string }) {
  return (
    <div className={light ? 'brandmark light' : 'brandmark'}>
      <span className="brand-glyph" aria-hidden="true">
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none">
          <path d="M4.5 5.5H12.5C16.6421 5.5 20 8.63401 20 12C20 15.366 16.6421 18.5 12.5 18.5H4.5V5.5Z" stroke="currentColor" strokeWidth="2.3" strokeLinejoin="round" />
          <circle cx="11.5" cy="12" r="2.2" fill="currentColor" />
        </svg>
      </span>
      <div className="brand-word">
        <span className="brand-name">dellivery<span className="brand-dot">.</span></span>
        {subtitle && <span className="brand-sub">{subtitle}</span>}
      </div>
    </div>
  );
}

export function formatLabel(value: string) {
  return value.toLowerCase().replaceAll('_', ' ').replace(/^./, c => c.toUpperCase());
}

export function StatusBadge({ value }: { value: string }) {
  const key = value.toLowerCase();
  return (
    <span className={`badge badge-${key}`}>
      <span className="badge-dot" aria-hidden="true" />
      {formatLabel(value)}
    </span>
  );
}

export function MetricCard({
  label,
  value,
  hint,
  tone = 'default',
  icon,
}: {
  label: string;
  value: number | string | undefined;
  hint: string;
  tone?: 'default' | 'ok' | 'warn' | 'danger';
  icon?: ReactNode;
}) {
  return (
    <article className={`kpi kpi-${tone}`}>
      <div className="kpi-top">
        <span className="kpi-label">{label}</span>
        {icon && <span className="kpi-icon">{icon}</span>}
      </div>
      <strong className="kpi-value">{value ?? '—'}</strong>
      <small className="kpi-hint">{hint}</small>
    </article>
  );
}

export function SkeletonRows({ count = 5 }: { count?: number }) {
  return (
    <div className="skeleton-list" aria-hidden="true">
      {Array.from({ length: count }).map((_, i) => (
        <div key={i} className="skeleton-row">
          <div className="skel skel-md" />
          <div className="skel skel-lg" />
          <div className="skel skel-pill" />
          <div className="skel skel-sm" />
        </div>
      ))}
    </div>
  );
}
