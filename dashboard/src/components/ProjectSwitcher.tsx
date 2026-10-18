import type {Row} from '../format';
export function ProjectSwitcher({projects,value,search,includeArchived,onSearch,onArchived,onChange}:{projects:Row[];value:string;search:string;includeArchived:boolean;onSearch:(value:string)=>void;onArchived:(value:boolean)=>void;onChange:(value:string)=>void}){
 const selected=projects.find(p=>p.id===value);
 return <details className="project-switcher" onKeyDown={e=>{if(e.key==='Escape'){e.currentTarget.open=false;e.currentTarget.querySelector('summary')?.focus();}}}>
  <summary aria-label="Switch project"><span className="project-glyph" aria-hidden="true">◇</span><span>{selected?.name||'Select project'}{selected?.archived_at&&<small>Archived</small>}</span><span aria-hidden="true">⌄</span></summary>
  <div className="switcher-panel"><label>Search projects<input type="search" value={search} onChange={e=>onSearch(e.target.value)} placeholder="Find a project…"/></label>
   <label>Current project<select value={value} onChange={e=>{onChange(e.target.value);const menu=e.currentTarget?.closest('details');if(menu){menu.open=false;menu.querySelector('summary')?.focus();}}}><option value="">Select project</option>{projects.filter(p=>(includeArchived||!p.archived_at)&&(p.id===value||p.name.toLowerCase().includes(search.toLowerCase()))).map(p=><option key={p.id} value={p.id}>{p.name}{p.archived_at?' · Archived':''}</option>)}</select></label>
   <label className="switch-label"><span>Include archived</span><input type="checkbox" role="switch" checked={includeArchived} onChange={e=>onArchived(e.target.checked)}/></label>
  </div>
 </details>;
}
