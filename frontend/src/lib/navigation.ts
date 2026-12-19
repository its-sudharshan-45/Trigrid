/**
 * Resolves where a user should land after signing in. Only same-origin absolute paths
 * are accepted so a crafted `from` value cannot redirect to another site.
 */
export function resolvePostLoginDestination(from: unknown): string {
  if (typeof from !== 'string' || !from.startsWith('/') || from.startsWith('//')) {
    return '/dashboard';
  }
  if (from.startsWith('/login') || from.startsWith('/register')) {
    return '/dashboard';
  }
  return from;
}
