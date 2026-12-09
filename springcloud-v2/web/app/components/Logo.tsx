export function Logo({ size = 26 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" fill="none" aria-hidden="true">
      <rect x="1" y="1" width="30" height="30" rx="9" fill="var(--accent)" fillOpacity="0.16" stroke="var(--accent)" strokeOpacity="0.5" />
      <rect x="9" y="12" width="2.6" height="8" rx="1.3" fill="var(--accent)" />
      <rect x="14.7" y="8" width="2.6" height="16" rx="1.3" fill="var(--accent)" />
      <rect x="20.4" y="13.5" width="2.6" height="5" rx="1.3" fill="var(--accent)" />
    </svg>
  );
}
