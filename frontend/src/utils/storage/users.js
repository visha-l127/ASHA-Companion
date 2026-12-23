import { loadUsers, saveUsers, addUser, deleteUser } from '../localStorage.js';

export const load = () => {
  return loadUsers();
};

export const save = (users) => {
  saveUsers(users);
};

export const add = (user) => {
  return addUser(user);
};

export const update = (id, fields) => {
  const users = loadUsers();
  const index = users.findIndex(u => u.id === id);
  if (index !== -1) {
    const updated = {
      ...users[index],
      ...fields,
      updatedAt: new Date().toISOString()
    };
    users[index] = updated;
    saveUsers(users);
    return updated;
  }
  return null;
};

export const remove = (id) => {
  return deleteUser(id);
};

// Expose standard "delete"
export { remove as delete };

export const findById = (id) => {
  const users = loadUsers();
  return users.find(u => u.id === id);
};

export const findAll = () => {
  return loadUsers();
};

export const search = (query) => {
  const users = loadUsers();
  const q = query.toLowerCase();
  return users.filter(u =>
    u.name.toLowerCase().includes(q) ||
    u.username.toLowerCase().includes(q) ||
    u.email.toLowerCase().includes(q) ||
    u.role.toLowerCase().includes(q)
  );
};

export const filter = (predicate) => {
  const users = loadUsers();
  return users.filter(predicate);
};
