import { useEffect, useRef, useState } from 'react';
import useReducedMotion from './useReducedMotion';

// Triggers a one-time visibility flag when an element scrolls into the viewport
export default function useReveal(threshold = 0.16) {
  const prefersReduced = useReducedMotion();
  const ref = useRef(null);
  const [isVisible, setIsVisible] = useState(
    () => typeof IntersectionObserver === 'undefined'
  );

  useEffect(() => {
    if (prefersReduced) return undefined;

    const node = ref.current;
    if (!node || typeof IntersectionObserver === 'undefined') return undefined;

    // Observe the element and reveal it once at least `threshold` (e.g. 16%) is visible
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0]?.isIntersecting) {
          setIsVisible(true);
          observer.unobserve(node);
        }
      },
      { threshold }
    );

    observer.observe(node);
    return () => observer.disconnect();
  }, [prefersReduced, threshold]);

  return { ref, isVisible: prefersReduced || isVisible };
}
