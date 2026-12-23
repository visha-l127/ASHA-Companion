const INITIAL_SYNC_LOGS = [
  {
    id: 'SL-001',
    recordId: 'HH-101',
    module: 'households',
    status: 'Synced',
    retryCount: 0,
    lastAttemptTime: '2026-07-06 14:30',
    details: 'Synced household Ramcharan Pillai (HH-MDK-042)'
  },
  {
    id: 'SL-002',
    recordId: 'PT-201',
    module: 'patients',
    status: 'Synced',
    retryCount: 0,
    lastAttemptTime: '2026-07-06 14:35',
    details: 'Synced patient Sunita Devi'
  }
];

export const load = () => {
  const data = localStorage.getItem('syncLogs');
  if (!data) {
    save(INITIAL_SYNC_LOGS);
    return INITIAL_SYNC_LOGS;
  }
  try {
    return JSON.parse(data);
  } catch (e) {
    return INITIAL_SYNC_LOGS;
  }
};

export const save = (list) => {
  localStorage.setItem('syncLogs', JSON.stringify(list));
};

export const add = (item) => {
  const list = load();
  const newItem = {
    ...item,
    id: `SL-${Math.floor(100 + Math.random() * 900)}`,
    lastAttemptTime: new Date().toISOString().replace('T', ' ').substring(0, 16)
  };
  save([newItem, ...list]);
  return newItem;
};

export const update = (id, fields) => {
  const list = load();
  const index = list.findIndex(l => l.id === id);
  if (index !== -1) {
    const updated = {
      ...list[index],
      ...fields,
      lastAttemptTime: new Date().toISOString().replace('T', ' ').substring(0, 16)
    };
    list[index] = updated;
    save(list);
    return updated;
  }
  return null;
};

export const remove = (id) => {
  const list = load();
  const filtered = list.filter(l => l.id !== id);
  if (filtered.length !== list.length) {
    save(filtered);
    return true;
  }
  return false;
};

export { remove as delete };

export const findById = (id) => {
  const list = load();
  return list.find(l => l.id === id);
};

export const findAll = () => {
  return load();
};

export const search = (query) => {
  const list = load();
  const q = query.toLowerCase();
  return list.filter(l => 
    l.module.toLowerCase().includes(q) || 
    l.status.toLowerCase().includes(q) ||
    l.details.toLowerCase().includes(q)
  );
};

export const filter = (predicate) => {
  return load().filter(predicate);
};
