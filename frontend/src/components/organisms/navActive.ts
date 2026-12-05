export function resolveActiveNavPath(
  pathname: string,
  items: ReadonlyArray<{ path: string }>,
  workspaceRole: 'learner' | 'teacher' | 'admin'
): string | null {
  const dashboardPath = `/${workspaceRole}/dashboard`;
  let bestMatch: string | null = null;

  for (const item of items) {
    const isMatch =
      item.path === dashboardPath
        ? pathname === item.path
        : pathname === item.path || pathname.startsWith(`${item.path}/`);

    if (isMatch && (bestMatch === null || item.path.length > bestMatch.length)) {
      bestMatch = item.path;
    }
  }

  return bestMatch;
}
