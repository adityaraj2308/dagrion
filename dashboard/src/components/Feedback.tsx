import {createContext, useCallback, useContext, useRef, useState, type ReactNode, type ButtonHTMLAttributes, type FormEvent} from 'react';
export class StaleResponse extends Error {}
export function message(error: unknown) {return error instanceof TypeError ? 'Unable to reach Dagrion. Your changes have not been discarded.' : error instanceof Error && error.name === 'TimeoutError' ? 'The request timed out. Check the current state before retrying.' : error instanceof Error ? error.message : 'Unable to complete this request.';}
const Context=createContext<(text:string, kind?:'success'|'error'|'warning'|'info')=>void>(()=>{});
export const useToast=()=>useContext(Context);
export function FeedbackProvider({children}:{children:ReactNode}) {
 const [items,setItems]=useState<{id:number;text:string;kind:string}[]>([]),next=useRef(0);
 const notify=useCallback((text:string,kind:'success'|'error'|'warning'|'info'='success')=>{const id=++next.current;setItems(list=>list.some(item=>item.text===text&&item.kind===kind)?list:[...list.slice(-3),{id,text,kind}]);window.setTimeout(()=>setItems(list=>list.filter(x=>x.id!==id)),kind==='error'?12000:6000);},[]);
 return <Context.Provider value={notify}>{children}<div className="toast-stack" aria-label="Notifications">{items.map(item=><div className={'toast '+item.kind} role={item.kind==='error'?'alert':'status'} key={item.id}><span aria-hidden="true">{item.kind==='success'?'✓':item.kind==='info'?'i':'!'}</span><span>{item.text}</span><button className="link" aria-label="Dismiss notification" onClick={()=>setItems(list=>list.filter(x=>x.id!==item.id))}>×</button></div>)}</div></Context.Provider>;
}
const PendingForm=createContext(false);
export function Button({onClick,children,pendingText='Working…',...props}:Omit<ButtonHTMLAttributes<HTMLButtonElement>,'onClick'>&{onClick?:()=>unknown;pendingText?:string}) {
 const [pending,setPending]=useState(false),lock=useRef(false),notify=useToast();
 const formPending=useContext(PendingForm) && !onClick && props.type !== 'button';
 return <button {...props} disabled={pending||formPending||!!props.disabled} aria-busy={pending||formPending} onClick={onClick?async()=>{if(lock.current)return;lock.current=true;setPending(true);try{await onClick();}catch(e){if(!(e instanceof StaleResponse))notify(message(e),'error');}finally{lock.current=false;setPending(false);}}:undefined}>{pending||formPending?<><span className="spinner" aria-hidden="true"/>{pendingText}</>:children}</button>;
}
export function Form({children,onSubmit,className,disabled=false}:{children:ReactNode;onSubmit:(e:FormEvent<HTMLFormElement>)=>unknown;className?:string;disabled?:boolean}) {
 const [pending,setPending]=useState(false),lock=useRef(false),notify=useToast();
 return <form onSubmit={async e=>{e.preventDefault();if(disabled||lock.current)return;lock.current=true;setPending(true);try{await onSubmit(e);}catch(error){if(!(error instanceof StaleResponse))notify(message(error),'error');}finally{lock.current=false;setPending(false);}}}><PendingForm.Provider value={pending}><fieldset className={className} disabled={pending||disabled} aria-busy={pending}>{children}{pending&&<small className="sr-only" role="status">Saving changes…</small>}</fieldset></PendingForm.Provider></form>;
}
export function Copy({value,label='Copy'}:{value:string;label?:string}){const [copied,setCopied]=useState(false),notify=useToast();return <Button className="link compact" aria-label={label} onClick={async()=>{await navigator.clipboard.writeText(value);setCopied(true);notify('Copied to clipboard');window.setTimeout(()=>setCopied(false),2000);}}>{copied?'✓ Copied':label}</Button>;}
export function JsonBlock({value,label='JSON'}:{value:unknown;label?:string}){const text=typeof value==='string'?value:JSON.stringify(value,null,2)??'No output recorded';return <div className="json-block"><div className="code-toolbar"><span>{label}</span><Copy value={text}/></div><pre>{text}</pre></div>;}
export function Brand(){return <div className="brand"><img src="/dagrion-mark-35d48b96b1a4.svg" width="28" height="28" alt=""/><span>Dagrion</span></div>;}
