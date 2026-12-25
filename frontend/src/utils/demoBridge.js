/**
 * Compile-time-gated bridge for Demo Mode helpers.
 * Every branch checks `import.meta.env.VITE_DEMO_MODE === 'true'` directly so
 * Vite/Rollup dead-code-eliminates all demo dynamic imports when building for Live Mode.
 */

export async function loadDemoHelper() {
  if (import.meta.env.VITE_DEMO_MODE === 'true') {
    return await import('../pages/Admin/localStorageHelper.js');
  }
  return null;
}

export async function demoAuditLog(facility, actor, action, severity) {
  if (import.meta.env.VITE_DEMO_MODE === 'true') {
    const helper = await import('../pages/Admin/localStorageHelper.js');
    helper.addAuditLog(facility, actor, action, severity);
  }
}

export async function hashDemoPassword(plainText) {
  if (import.meta.env.VITE_DEMO_MODE === 'true') {
    const sec = await import('./security.js');
    return sec.hashPassword(plainText);
  }
  return null;
}

export async function loadDemoAuthDeps() {
  if (import.meta.env.VITE_DEMO_MODE === 'true') {
    const [helper, mockData, security, jwt] = await Promise.all([
      import('../pages/Admin/localStorageHelper.js'),
      import('../data/mockData.js'),
      import('./security.js'),
      import('./jwt.js'),
    ]);
    return { helper, mockData, security, jwt };
  }
  return null;
}
