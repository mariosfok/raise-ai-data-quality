import { useEffect, useState } from 'react';
import useReducedMotion from '../../hooks/useReducedMotion';
import useReveal from '../../hooks/useReveal';

// Animates a numeric metric from 0 up to `target` when scrolled into view
export default function CountUpStat({ target, suffix = '', staticText, label, detail, tone }) {
  const prefersReduced = useReducedMotion();
  const { ref, isVisible } = useReveal(0.25);
  const [displayValue, setDisplayValue] = useState(`0${suffix}`);

  useEffect(() => {
    if (staticText || prefersReduced || !isVisible) return undefined;

    const durationMs = 850;
    const startTime = performance.now();
    let rafId = null;

    const animate = (now) => {
      const progress = Math.min(1, (now - startTime) / durationMs);
      // Ease-out cubic curve so the counter slows down smoothly at the end
      const eased = 1 - Math.pow(1 - progress, 3);
      const current = Math.round(eased * target);
      setDisplayValue(`${current}${suffix}`);

      if (progress < 1) {
        rafId = window.requestAnimationFrame(animate);
      }
    };

    rafId = window.requestAnimationFrame(animate);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
    };
  }, [isVisible, prefersReduced, target, suffix, staticText]);

  const shownValue = staticText
    ? staticText
    : prefersReduced
      ? `${target}${suffix}`
      : displayValue;

  return (
    <div ref={ref} className={`spec-card spec-card--${tone} ${isVisible ? 'is-visible' : ''}`}>
      <span className="spec-value">{shownValue}</span>
      <span className="spec-label">{label}</span>
      <span className="spec-detail">{detail}</span>
    </div>
  );
}
