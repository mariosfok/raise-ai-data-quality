import { useEffect, useRef } from 'react';
import useReducedMotion from '../../hooks/useReducedMotion';

const SPACING = 28; // distance between dots (smaller = denser, sharper grid)
const RADIUS = 130; // how far the mouse influences the dots
const PUSH = 2.2; // how strongly the mouse kicks a dot away
const SPRING = 0.06; // how fast a dot is pulled back to its home position
const DAMPING = 0.86; // friction: lower = stops quicker, higher = wobbles longer

// A canvas of dots with simple spring physics: the mouse kicks nearby dots away,
// and they wobble back to their place. Scrolling adds a parallax drift.
// The canvas is "sticky" so it always covers the visible part of the page.
export default function InteractiveBackground() {
  const canvasRef = useRef(null);
  const prefersReduced = useReducedMotion();

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return undefined;
    const ctx = canvas.getContext('2d');

    let width = 0;
    let height = 0;
    let rafId = null;
    let dots = []; // each dot: { hx, hy, ox, oy, vx, vy } (home position, offset, velocity)
    const mouse = { x: -9999, y: -9999 };
    const scroll = { target: window.scrollY, smooth: window.scrollY };

    // Builds the dots for the current canvas size
    const build = () => {
      // Cap the pixel ratio at 2: crisp on retina screens without wasting performance
      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      width = canvas.clientWidth;
      height = canvas.clientHeight;
      canvas.width = Math.round(width * dpr);
      canvas.height = Math.round(height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

      dots = [];
      for (let y = -SPACING; y < height + SPACING * 2; y += SPACING) {
        for (let x = SPACING / 2; x < width + SPACING; x += SPACING) {
          dots.push({ hx: x, hy: y, ox: 0, oy: 0, vx: 0, vy: 0 });
        }
      }
    };

    const draw = () => {
      rafId = null;
      scroll.smooth += (scroll.target - scroll.smooth) * 0.1;
      const velocity = scroll.target - scroll.smooth;
      // Dots drift at 30% of the scroll speed (parallax); wrapped so the grid never runs out
      const drift = (((scroll.smooth * 0.3) % SPACING) + SPACING) % SPACING;

      ctx.clearRect(0, 0, width, height);
      ctx.fillStyle = getComputedStyle(canvas).getPropertyValue('--accent').trim() || '#2dd4bf';

      let energy = 0; // total movement; if ~0 the animation can stop

      for (const d of dots) {
        const px = d.hx + d.ox;
        const py = d.hy + drift + d.oy;

        // 1. Mouse kick: push dots that are inside the radius away from the cursor
        const dx = px - mouse.x;
        const dy = py - mouse.y;
        const dist = Math.sqrt(dx * dx + dy * dy);
        let glow = 0;
        if (dist < RADIUS) {
          const force = 1 - dist / RADIUS; // 1 at the cursor, 0 at the edge
          d.vx += (dx / (dist || 1)) * force * PUSH;
          d.vy += (dy / (dist || 1)) * force * PUSH;
          glow = force;
        }

        // 2. Spring back towards home, then apply friction
        d.vx += -d.ox * SPRING;
        d.vy += -d.oy * SPRING;
        d.vx *= DAMPING;
        d.vy *= DAMPING;
        d.ox += d.vx;
        d.oy += d.vy;
        energy += Math.abs(d.vx) + Math.abs(d.vy);

        // 3. Draw: dots glow and grow when they are moving or near the cursor
        const speed = Math.min(1, Math.abs(d.vx) + Math.abs(d.vy));
        const lit = Math.max(glow, speed);
        ctx.globalAlpha = 0.2 + lit * 0.7;
        ctx.beginPath();
        ctx.arc(d.hx + d.ox, d.hy + drift + d.oy + velocity * 0.05, 1 + lit * 1.4, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.globalAlpha = 1;

      // Keep animating while dots still move, scroll is catching up, or the mouse is inside
      if (energy > 0.05 || Math.abs(velocity) > 0.1 || mouse.x > -9000) {
        rafId = requestAnimationFrame(draw);
      }
    };

    const schedule = () => {
      if (!rafId) rafId = requestAnimationFrame(draw);
    };

    const onMove = (e) => {
      const rect = canvas.getBoundingClientRect();
      mouse.x = e.clientX - rect.left;
      mouse.y = e.clientY - rect.top;
      schedule();
    };
    const onLeave = () => {
      mouse.x = -9999;
      mouse.y = -9999;
      schedule();
    };
    const onScroll = () => {
      scroll.target = window.scrollY;
      schedule();
    };
    const onResize = () => {
      build();
      schedule();
    };

    build();
    draw();

    // Reduced motion: static dots only
    if (prefersReduced) return undefined;

    window.addEventListener('mousemove', onMove, { passive: true });
    document.addEventListener('mouseleave', onLeave);
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', onResize);
    return () => {
      if (rafId) cancelAnimationFrame(rafId);
      window.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseleave', onLeave);
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onResize);
    };
  }, [prefersReduced]);

  return <canvas ref={canvasRef} className="ov-bg-canvas" aria-hidden="true" />;
}
