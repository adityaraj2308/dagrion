/** Static product illustration only; no runtime records, requests or telemetry. */
function TaskIcon({kind}: {kind:string}) {
  switch(kind) {
    case 'ingest': return <path d="m4 2 17 11L4 24Z" fill="currentColor" stroke="none"/>;
    case 'storage': case 'transform': return <><ellipse cx="13" cy="5" rx="10" ry="4"/><path d="M3 5v16c0 5 20 5 20 0V5M3 11c0 5 20 5 20 0M3 16c0 5 20 5 20 0"/></>;
    case 'enrich': return <path d="m7 6-6 7 6 7m12-14 6 7-6 7M16 2l-6 22"/>;
    case 'validate': return <><circle cx="13" cy="4" r="3"/><circle cx="4" cy="22" r="3"/><circle cx="22" cy="22" r="3"/><path d="M12 7 5 19M14 7l7 12"/></>;
    case 'publish': return <g fill="currentColor" stroke="none"><rect x="2" y="17" width="5" height="8"/><rect x="10" y="10" width="5" height="15"/><rect x="18" y="3" width="5" height="22"/></g>;
    case 'notify': return <><path d="m13 1 11 6v13l-11 6-11-6V7Zm0 12L2 7m11 6 11-6M13 13v13"/></>;
    case 'retry': return <><path d="M3 10a10 10 0 0 1 18-5l3 4M24 1v8h-8M23 17A10 10 0 0 1 5 22l-3-4M2 26v-8h8"/></>;
    default: return <>{[2,11,20].map(y=><g key={y}><rect x="1" y={y} width="25" height="6" rx="2"/><path d={`M5 ${y+3}h2m3 0h1`}/></g>)}</>;
  }
}
export function AuthVisual() {
  const nodes=[{name:'ingest',x:345,y:244,done:true},{name:'transform',x:222,y:375,done:true},{name:'enrich',x:493,y:375},{name:'validate',x:347,y:515,done:true},{name:'publish',x:241,y:641},{name:'notify',x:487,y:641}];
  return <aside className="auth-visual"><div className="auth-dag" aria-hidden="true">
    <svg viewBox="0 0 980 940" focusable="false">
      <defs>
        <pattern id="auth-grid" width="28" height="27" patternUnits="userSpaceOnUse"><circle cx="3" cy="11" r=".8" fill="currentColor"/></pattern>
        <radialGradient id="auth-atmosphere"><stop stopColor="currentColor" stopOpacity=".12"/><stop offset="1" stopColor="currentColor" stopOpacity="0"/></radialGradient>
        <linearGradient id="auth-card-fill" x2="1" y2="1"><stop stopColor="var(--toolbar-surface)"/><stop offset="1" stopColor="var(--surface)"/></linearGradient>
        <linearGradient id="auth-card-border" x2="1" y2=".5"><stop stopColor="currentColor" stopOpacity=".65"/><stop offset="1" stopColor="var(--border)"/></linearGradient>
        <filter id="auth-point-glow" x="-200%" y="-200%" width="500%" height="500%"><feGaussianBlur stdDeviation="5"/></filter>
        <filter id="auth-edge-glow" x="-20%" y="-20%" width="140%" height="140%"><feGaussianBlur stdDeviation="2"/></filter>
        <marker id="auth-dependency-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="m1 1 7 4-7 4Z" fill="currentColor"/></marker>
        <g id="auth-workflow-paths" fill="none">
          <path d="M438 306C438 362 307 307 307 371M438 306C438 362 583 307 583 371"/>
          <path d="M307 438v10c0 58 131-9 131 63M583 438v10c0 58-145-9-145 63"/>
          <path d="M438 577C438 639 311 572 311 637M438 577C438 639 579 572 579 637" strokeDasharray="4 5"/>
        </g>
      </defs>
      <g className="auth-ambient">
        <ellipse cx="70" cy="35" rx="500" ry="330" fill="url(#auth-atmosphere)"/>
        <ellipse cx="240" cy="935" rx="410" ry="250" fill="url(#auth-atmosphere)"/>
        <rect width="960" height="940" fill="url(#auth-grid)" opacity=".2"/>
        <g fill="none" stroke="currentColor" strokeWidth=".7" opacity=".09"><path d="M-80 150C230 230 190 600-20 675M-50 345C210 310 170 440 360 490S650 580 682 400 650 115 425 65 190 290 165 375M630 204C895 175 910 548 736 641M110 615C290 820 260 720 303 839M0 940C70 737 423 709 653 778M660 662C815 651 871 839 768 954"/></g>
        <g fill="none" stroke="currentColor" strokeWidth="1" opacity=".6"><path d="M315 176C348 180 342 192 368 223M720 497h-25c-13 0-22-10-36-20M294 806l-27-37"/></g>
        {[[368,223],[645,202],[130,352],[659,477],[202,704],[267,769],[785,739]].map(([x,y])=><g key={`${x}-${y}`}><circle cx={x} cy={y} r="8" fill="currentColor" filter="url(#auth-point-glow)" opacity=".65"/><circle cx={x} cy={y} r="3.5" fill="currentColor"/></g>)}
      </g>
      <use href="#auth-workflow-paths" className="auth-edge-halo"/>
      <use href="#auth-workflow-paths" className="auth-dag-edges" markerEnd="url(#auth-dependency-arrow)"/>
      {nodes.map(({name,x,y,done})=><g key={name} transform={`translate(${x} ${y})`} className="auth-task-card">
        <rect width="194" height="63" rx="12"/>
        <g className="auth-task-icon" transform="translate(22 19) scale(.85)"><TaskIcon kind={name}/></g>
        <text x="65" y="38">{name}</text>
        {done?<g className="auth-success"><circle cx="164" cy="32" r="10"/><path d="m159 32 4 4 7-8"/></g>:<circle className={`auth-task-ring${name==='notify'?' auth-task-ring--pending':''}`} cx="164" cy="32" r="9"/>}
      </g>)}
      <g className="auth-callout" transform="translate(88 127)"><rect width="227" height="90" rx="15"/><g className="auth-task-icon" transform="translate(24 24)"><TaskIcon kind="storage"/></g><text x="75" y="31" className="auth-callout-title">Durable state</text><text x="75" y="54">Every execution<tspan x="75" dy="20">is recorded.</tspan></text></g>
      <g className="auth-callout" transform="translate(721 451)"><rect width="202" height="88" rx="15"/><g className="auth-task-icon" transform="translate(20 23)"><TaskIcon kind="retry"/></g><text x="64" y="30" className="auth-callout-title">Reliable retries</text><text x="64" y="53">Automatic recovery<tspan x="64" dy="20">from failures.</tspan></text></g>
      <g className="auth-callout" transform="translate(294 759)"><rect width="271" height="93" rx="15"/><g className="auth-task-icon" transform="translate(25 23)"><TaskIcon kind="worker"/></g><text x="76" y="31" className="auth-callout-title">Distributed workers</text><text x="76" y="54">Scale execution<tspan x="76" dy="20">across your infrastructure.</tspan></text></g>
    </svg>
  </div></aside>;
}
