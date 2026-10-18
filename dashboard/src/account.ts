export function compactName(fullName: unknown, email: unknown): string {
  return typeof fullName==='string' && fullName.trim() ? fullName.trim().split(/\s+/u)[0] : typeof email==='string' && email ? email : 'Account';
}
export function passwordError(value: string): string {
  if(new TextEncoder().encode(value).length>72)return 'Password must not exceed 72 UTF-8 bytes.';
  return Array.from(value).length<10 ? 'Use at least 10 characters.' : '';
}
