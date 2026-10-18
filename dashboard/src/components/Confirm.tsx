import {useEffect, useRef, useState} from 'react';
export type Confirm = (message: string, expected?: string) => Promise<boolean>;
export function useConfirm() {
  const [request, setRequest] = useState<{message: string; expected?: string; done: (value: boolean) => void} | null>(null);
  const confirm: Confirm = (message, expected) => new Promise(done => setRequest({message, expected, done}));
  const close = (value: boolean) => {request?.done(value); setRequest(null);};
  return {confirm, modal: request && <Confirmation message={request.message} expected={request.expected} close={close}/>};
}
export function Confirmation({message, expected, close}: {message: string; expected?: string; close: (value: boolean) => void}) {
  const title=message.split('?')[0]+'?';
  const action=/delete account/i.test(message)?'Delete account':/delete workflow definition/i.test(message)?'Delete definition':/delete version/i.test(message)?'Delete version':/delete.*project/i.test(message)?'Delete project':/publish/i.test(message)?'Publish version':/revoke/i.test(message)?'Revoke key':/restore/i.test(message)?'Restore':/archive|hide/i.test(message)?'Archive':/log out/i.test(message)?'Log out':/discard/i.test(message)?'Discard draft':'Continue';
  const dialog = useRef<HTMLDialogElement>(null);
  const [value, setValue] = useState('');
  useEffect(() => {
    const previous=document.activeElement as HTMLElement|null;
    const node=dialog.current;node?.showModal();
    return()=>{node?.close();window.setTimeout(()=>{if(previous?.isConnected)previous.focus();},0);};
  }, []);
  return <dialog ref={dialog} aria-labelledby="confirmation-title" onCancel={e => {e.preventDefault(); close(false);}}>
    <h2 id="confirmation-title">{title}</h2><p>{message}</p>
    {expected && <label>Type <strong>{expected}</strong> to confirm<input autoComplete="off" value={value} onChange={e => setValue(e.target.value)}/></label>}
    <div className="actions"><button autoFocus className="secondary" onClick={() => close(false)}>Cancel</button><button className={/delete|revoke|cancel|discard/i.test(message)?"danger":""} disabled={expected !== undefined && value !== expected} onClick={() => close(true)}>{action}</button></div>
  </dialog>;
}
