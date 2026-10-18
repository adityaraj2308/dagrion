import {AuthVisual} from './AuthVisual';
import {Brand, message, useToast} from './Feedback';
import {passwordError} from '../account';
import {useEffect, useRef, useState} from 'react';
async function request(path: string, body?: unknown) {
  const response = await fetch('/api/auth/' + path, {method: body ? 'POST' : 'GET', headers: {'Content-Type': 'application/json'}, body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(15000)});
  const value = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(path==='register'&&response.status===409 ? 'An account with this email already exists. Log in instead.' : value.error || (response.status === 429 ? 'Too many attempts. Please wait one minute.' : 'Request could not be completed.'));
  return value;
}
export function Auth({onAuthenticated}: {onAuthenticated: (token: string) => void}) {
  const notify=useToast();
  const [fullName,setFullName]=useState('');
  const [fragment] = useState(() => new URLSearchParams(location.hash.slice(1)));
  const [mode, setMode] = useState(fragment.has('reset') ? 'reset' : fragment.has('verify') ? 'verify' : 'login');
  const [visible, setVisible] = useState(false);
  const [email, setEmail] = useState(''), [password, setPassword] = useState('');
  const [config, setConfig] = useState<Record<string, boolean>>({});
  const [busy, setBusy] = useState(fragment.has('verify')), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const initialized = useRef(false);
  const verificationRequest = useRef<Promise<unknown> | null>(null);
  useEffect(() => {
    if (initialized.current) return; initialized.current = true;
    history.replaceState(null, '', location.pathname);
    void request('configuration').then(setConfig).catch(() => setError('Could not load authentication configuration. Refresh to retry.'));
    if (fragment.has('auth-error')) setError('Provider login was not completed. Verify any existing account email before connecting a provider, then try again.');
    if (fragment.has('oauth')) {
      setBusy(true);
      void request('oauth-exchange', {token: fragment.get('oauth')}).then(value => onAuthenticated(value.token)).catch(e => setError(e.message)).finally(() => setBusy(false));
    }
  }, [fragment, onAuthenticated]);
  // StrictMode may replay effects: reuse the request, but attach a live subscriber each time.
  useEffect(() => {
    if (!fragment.has('verify')) return;
    let active = true;
    verificationRequest.current ??= request('verify-email', {token: fragment.get('verify')});
    void verificationRequest.current.then(() => {
      if (active) {setMode('verified'); setError('');}
    }).catch(failure => {
      if (active) {setMode('verification-error'); setError(message(failure));}
    }).finally(() => {if (active) {setBusy(false); fragment.delete('verify');}});
    return () => {active = false;};
  }, [fragment]);
  function change(next: string) {
    if (busy) return;
    setMode(next); setFullName(''); setEmail(''); setPassword(''); setVisible(false);
    setError(''); setNotice(''); setBusy(false);
    fragment.delete('reset'); fragment.delete('verify');
  }
  async function submit() {
    if(busy)return;
    setBusy(true); setError(''); setNotice('');
    try {
      if(['register','reset'].includes(mode)&&passwordError(password))throw new Error(passwordError(password));
      if(mode==='register'&&!fullName.trim())throw new Error('Full name is required.');
      const path = mode === 'forgot' ? 'forgot-password' : mode === 'reset' ? 'reset-password' : mode === 'resend' ? 'resend-verification' : mode;
      const body = ['forgot', 'resend'].includes(mode) ? {email} : mode === 'reset' ? {token: fragment.get('reset'), password} : mode==='register'?{fullName:fullName.trim(),email,password}: {email, password};
      const result = await request(path, body);
      setPassword('');
      if (mode==='register') {setMode('check-email');setNotice('');notify('Account created. Check your email.');}
      else if (result.token) onAuthenticated(result.token);
      else {setNotice(result.message || 'Password updated. Log in with your new password.');if(mode==='reset'){setMode('login');setEmail('');setFullName('');setVisible(false);fragment.delete('reset');}}
    } catch (failure) {const detail=message(failure);if(mode==='login'&&detail.includes('Verify your email')){setMode('check-email');setPassword('');setVisible(false);}else setError(detail);} finally {setBusy(false);}
  }
  async function resend() {
    if(busy)return;setBusy(true);setError('');setNotice('');
    try {const result=await request('resend-verification',{email});setNotice(result.message);notify('Verification requested');}
    catch(failure){setError(message(failure));}finally{setBusy(false);}
  }
  const titles: Record<string, string> = {verified:'Email verified', login: 'Every task. A durable record.', register: 'Create your account', 'check-email':'Check your email', forgot: 'Reset your password', reset: 'Choose a new password', verify: 'Verifying your email', 'verification-error':'Verification link unavailable', resend: 'Request verification email'};
  return <main className="auth-shell"><div className={['login','register'].includes(mode)?'auth-composition auth-composition--wide':'auth-composition'}>{['login','register'].includes(mode)&&<AuthVisual/>}<div className="auth-content"><div className="auth-masthead"><Brand/></div><section className="auth-panel"><small className="eyebrow">WORKFLOW CONTROL PLANE</small><h1>{mode==='login'?<>Every task.<br/>A durable record.</>:titles[mode]}</h1><p>{mode === 'login' ? 'Define DAG workflows, dispatch work across distributed workers, and inspect every execution.' : mode === 'register' ? 'Start with an empty workspace. Create only what you need.' : mode === 'forgot' ? 'Request a secure, single-use password reset link.' : mode === 'reset' ? 'Choose a unique password to secure your account.' : mode==='check-email'?<>Verify {email} before continuing to Dagrion.<br/>Check your inbox and spam folder.</> : mode==='verified'?'Your Dagrion account is ready.':mode==='verify'?'Checking your single-use verification link…':mode==='verification-error'?'The link may have expired or already been used. Request a new link, or log in if you have already verified.':'Confirm ownership of your email address.'}</p>
    {mode === 'login' && <div className="oauth-options">{['google', 'github'].map(provider => <div key={provider}><button className="secondary oauth-button" disabled={!config[provider] || busy} onClick={() => location.assign('/api/auth/oauth2/authorization/' + provider)}><span className="provider-mark" aria-hidden="true">{provider === 'google' ? 'G' : 'GH'}</span>Continue with {provider === 'google' ? 'Google' : 'GitHub'}{!config[provider]&&<small className="provider-state">Unavailable</small>}</button></div>)}</div>}
    {mode === 'login' && <div className="auth-divider"><span>or use email</span></div>}
    {['login','register','forgot','reset','resend'].includes(mode)&&<form onSubmit={e => {e.preventDefault(); void submit();}}><fieldset disabled={busy}>
      {mode==='register'&&<label>Full name<input autoComplete="name" required maxLength={120} value={fullName} onChange={e=>setFullName(e.target.value)}/></label>}
      {!['reset', 'verify'].includes(mode) && <label>Email<input type="email" autoComplete="username" required maxLength={254} value={email} onChange={e => setEmail(e.target.value)}/></label>}
      {['login', 'register', 'reset'].includes(mode) && <label>Password<div className="password-control"><input type={visible?'text':'password'} autoComplete={mode==='login'?'current-password':'new-password'} required minLength={mode==='login'?undefined:10} maxLength={72} value={password} onChange={e=>setPassword(e.target.value)}/><button type="button" className="link" aria-label={visible?'Hide password':'Show password'} aria-pressed={visible} onClick={()=>setVisible(!visible)}>{visible?'Hide':'Show'}</button></div>{mode!=='login'&&<><small>Minimum 10 characters</small>{new TextEncoder().encode(password).length>72&&<small className="error" role="alert">Password must not exceed 72 UTF-8 bytes.</small>}</>}</label>}
      {['forgot', 'resend','register'].includes(mode) && !config.email && <p>Email delivery is not configured on this installation.</p>}
      <button className="auth-submit" aria-busy={busy} disabled={['forgot', 'resend','register'].includes(mode) && !config.email}>{busy ? 'Please wait…' : mode === 'login' ? 'Log in' : mode === 'register' ? 'Create account' : mode === 'reset' ? 'Set password' : 'Send link'}</button>
    </fieldset></form>}
    {mode==='check-email'&&<div className="verification-actions">{!config.email&&<p>Email delivery is unavailable. Ask the installation operator to configure it before continuing.</p>}<button disabled={busy||!config.email} aria-busy={busy} onClick={()=>void resend()}>{busy?'Requesting…':'Resend verification email'}</button><p>Wrong email? <button className="link" disabled={busy} onClick={()=>change('register')}>Create another account</button></p></div>}
    {mode==='verify'&&<p className="verification-progress" role="status" aria-live="polite"><span className="spinner" aria-hidden="true"/>Verifying…</p>}
    {mode==='verified'&&<button className="auth-submit" onClick={()=>change('login')}>Continue to Dagrion</button>}
    {error && <p className="error auth-feedback" role="alert">{error}</p>}{notice && <p className="notice auth-feedback" role="status">{notice}</p>}
    {mode==='verification-error'&&<button className="auth-submit" onClick={()=>change('resend')}>Request a new verification link</button>}
    <div className="auth-links">{!['login','verified','verify'].includes(mode) && <button disabled={busy} className="link" onClick={() => change('login')}>Back to login</button>}{mode === 'login' && <><button disabled={busy} className="link" onClick={() => change('forgot')}>Forgot password?</button><button disabled={busy} className="link" onClick={() => change('register')}>Create account</button></>}</div>
  </section></div></div></main>;
}
