/**
 * Minimal vector illustrations for RAISE AI in three compact variants:
 *  - "waving": full robot with 3 stacked data disks & waving arm (Overview banner)
 *  - "peeking": head + two tiny hands gripping the top edge of the floating FAB button
 *  - "avatar": circular badge with mini robot head (chat header)
 */
export default function RobotIcon({
  variant = 'avatar',
  size = 36,
  eyeOffset = { x: 0, y: 0 },
  className = '',
}) {
  const ex = eyeOffset?.x || 0;
  const ey = eyeOffset?.y || 0;

  if (variant === 'waving') {
    const height = Math.round((size * 150) / 154);
    return (
      <svg
        viewBox="0 0 154 150"
        width={size}
        height={height}
        fill="none"
        className={`raise-robot raise-robot--waving ${className}`.trim()}
        aria-hidden="true"
      >
        {/* Antenna */}
        <line x1="74" y1="16" x2="74" y2="29" stroke="#2dd4bf" strokeWidth="4" strokeLinecap="round" />
        <circle cx="74" cy="13" r="5" fill="#2dd4bf" />

        {/* Side ears */}
        <rect x="25" y="46" width="9" height="23" rx="4.5" fill="#1ea896" />
        <rect x="114" y="46" width="9" height="23" rx="4.5" fill="#1ea896" />

        {/* Head shell & dark visor */}
        <rect x="33" y="29" width="82" height="58" rx="20" fill="#2dd4bf" />
        <rect x="43" y="38" width="62" height="40" rx="13" fill="#0b1218" />

        {/* Friendly eyes & smile that gently follow the mouse cursor */}
        <g
          style={{
            transform: `translate(${ex.toFixed(2)}px, ${ey.toFixed(2)}px)`,
            transition: 'transform 120ms ease-out',
          }}
        >
          <circle cx="60" cy="54" r="5.2" fill="#2dd4bf" />
          <circle cx="88" cy="54" r="5.2" fill="#2dd4bf" />
          <path
            d="M 65 65 Q 74 72 83 65"
            fill="none"
            stroke="#2dd4bf"
            strokeWidth="3.4"
            strokeLinecap="round"
          />
        </g>

        {/* Left relaxed arm */}
        <path
          d="M 42 100 Q 26 105 27 123"
          stroke="#2dd4bf"
          strokeWidth="6.5"
          strokeLinecap="round"
        />
        <circle cx="27" cy="126" r="5.5" fill="#2dd4bf" />

        {/* Right waving arm + subtle motion arcs */}
        <g className="raise-robot-arm">
          <path
            d="M 106 101 Q 129 94 134 68"
            stroke="#2dd4bf"
            strokeWidth="6.5"
            strokeLinecap="round"
          />
          <circle cx="135" cy="64" r="6.5" fill="#2dd4bf" />
          <path
            d="M 142 54 Q 147 61 144 68"
            stroke="#2dd4bf"
            strokeWidth="2.2"
            strokeLinecap="round"
            opacity="0.7"
          />
          <path
            d="M 148 50 Q 153 60 149 71"
            stroke="#2dd4bf"
            strokeWidth="2"
            strokeLinecap="round"
            opacity="0.4"
          />
        </g>

        {/* 3 stacked data disks with status LEDs */}
        <rect x="43" y="95" width="62" height="14" rx="7" fill="#13222e" stroke="#2dd4bf" strokeWidth="2.2" />
        <circle cx="54" cy="102" r="2.8" fill="#34e3a0" />
        <line x1="63" y1="102" x2="94" y2="102" stroke="#537086" strokeWidth="2.4" strokeLinecap="round" />

        <rect x="43" y="113" width="62" height="14" rx="7" fill="#13222e" stroke="#2dd4bf" strokeWidth="2.2" />
        <circle cx="54" cy="120" r="2.8" fill="#34e3a0" />
        <line x1="63" y1="120" x2="94" y2="120" stroke="#537086" strokeWidth="2.4" strokeLinecap="round" />

        <rect x="43" y="131" width="62" height="14" rx="7" fill="#13222e" stroke="#2dd4bf" strokeWidth="2.2" />
        <circle cx="54" cy="138" r="2.8" fill="#fbbf24" />
        <line x1="63" y1="138" x2="94" y2="138" stroke="#537086" strokeWidth="2.4" strokeLinecap="round" />
      </svg>
    );
  }

  if (variant === 'peeking') {
    const height = Math.round((size * 68) / 100);
    return (
      <svg
        viewBox="0 0 100 68"
        width={size}
        height={height}
        fill="none"
        className={`raise-robot raise-robot--peeking ${className}`.trim()}
        aria-hidden="true"
      >
        {/* Antenna */}
        <line x1="50" y1="9" x2="50" y2="20" stroke="#2dd4bf" strokeWidth="3.5" strokeLinecap="round" />
        <circle cx="50" cy="7" r="4.2" fill="#2dd4bf" />

        {/* Ears */}
        <rect x="11" y="33" width="7.5" height="18" rx="3.75" fill="#1ea896" />
        <rect x="81.5" y="33" width="7.5" height="18" rx="3.75" fill="#1ea896" />

        {/* Head shell & visor */}
        <rect x="17" y="19" width="66" height="45" rx="16" fill="#2dd4bf" />
        <rect x="25" y="26" width="50" height="31" rx="10" fill="#0b1218" />

        {/* Eyes & smile */}
        <circle cx="39" cy="39" r="4.2" fill="#2dd4bf" />
        <circle cx="61" cy="39" r="4.2" fill="#2dd4bf" />
        <path
          d="M 43 48 Q 50 54 57 48"
          fill="none"
          stroke="#2dd4bf"
          strokeWidth="2.8"
          strokeLinecap="round"
        />

        {/* Two tiny hands gripping the top rim of the button */}
        <circle cx="24" cy="59" r="7.5" fill="#2dd4bf" stroke="#0b1218" strokeWidth="2.2" />
        <circle cx="76" cy="59" r="7.5" fill="#2dd4bf" stroke="#0b1218" strokeWidth="2.2" />
      </svg>
    );
  }

  // Default: 'avatar' — dark circular badge with mini robot head
  return (
    <svg
      viewBox="0 0 40 40"
      width={size}
      height={size}
      fill="none"
      className={`raise-robot raise-robot--avatar ${className}`.trim()}
      aria-hidden="true"
    >
      <circle cx="20" cy="20" r="19" fill="#0b141c" stroke="rgba(45, 212, 191, 0.25)" strokeWidth="1.2" />
      <line x1="20" y1="8.5" x2="20" y2="13" stroke="#2dd4bf" strokeWidth="2" strokeLinecap="round" />
      <circle cx="20" cy="7.5" r="2.1" fill="#2dd4bf" />
      <rect x="10" y="13" width="20" height="15" rx="6" fill="#2dd4bf" />
      <circle cx="16.2" cy="20.5" r="2.2" fill="#0b141c" />
      <circle cx="23.8" cy="20.5" r="2.2" fill="#0b141c" />
    </svg>
  );
}
