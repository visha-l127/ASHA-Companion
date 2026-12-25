import { handleMockRequest } from '../mocks/mockApiClient.js';

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '').trim().replace(/\/+$/, '');

// Helper to get stored JWT token
export const getAuthToken = () => {
  return sessionStorage.getItem('asha_ehr_token') || localStorage.getItem('asha_ehr_token');
};

// In-flight GET request map to prevent duplicate concurrent network requests
const inFlightGetRequests = new Map();

async function executeRequest(endpoint, options = {}) {
  const token = getAuthToken();
  const headers = {
    'Content-Type': 'application/json',
    ...options.headers,
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const url = endpoint.startsWith('http') ? endpoint : `${API_BASE_URL}${endpoint}`;

  const response = await fetch(url, {
    ...options,
    headers,
  });

  if (!response.ok) {
    if (response.status === 401) {
      // Clear stale tokens
      localStorage.removeItem('asha_ehr_token');
      sessionStorage.removeItem('asha_ehr_token');
      window.dispatchEvent(new Event('auth_logout'));
    }
    let errorMessage = `HTTP Error ${response.status}: ${response.statusText}`;
    try {
      const errorJson = await response.json();
      if (errorJson.message) {
        errorMessage = errorJson.message;
      }
    } catch {
      // Ignore JSON parse error on non-json body
    }
    throw new Error(errorMessage);
  }

  // Handle empty 204 or empty string body
  const text = await response.text();
  return text ? JSON.parse(text) : {};
}

/**
 * Generic fetch wrapper with automatic JWT header, JSON error parsing,
 * in-flight GET deduplication, and demo-mode interception.
 * @param {string} endpoint
 * @param {RequestInit} [options]
 * @returns {Promise<any>}
 */
export async function apiRequest(endpoint, options = {}) {
  if (import.meta.env.VITE_DEMO_MODE === 'true') {
    return handleMockRequest(endpoint, options);
  }

  const method = (options.method || 'GET').toUpperCase();

  // Deduplicate identical in-flight GET requests
  if (method === 'GET') {
    const key = `${endpoint}`;
    if (inFlightGetRequests.has(key)) {
      return inFlightGetRequests.get(key);
    }
    const requestPromise = (async () => {
      try {
        return await executeRequest(endpoint, options);
      } finally {
        inFlightGetRequests.delete(key);
      }
    })();
    inFlightGetRequests.set(key, requestPromise);
    return requestPromise;
  }

  return executeRequest(endpoint, options);
}

// ----------------- Auth API -----------------
export const authApi = {
  login: async (credentials) => {
    return apiRequest('/auth/login', {
      method: 'POST',
      body: JSON.stringify(credentials),
    });
  },

  register: async (data) => {
    return apiRequest('/auth/register', {
      method: 'POST',
      body: JSON.stringify(data),
    });
  },

  changePassword: async (data) => {
    return apiRequest('/auth/change-password', {
      method: 'POST',
      body: JSON.stringify(data),
    });
  },

  getProfile: async () => {
    return apiRequest('/users/profile');
  },

  checkHealth: async () => {
    return apiRequest('/health');
  },
};

// ----------------- Dashboard & Reports API -----------------
export const dashboardApi = {
  getSummary: async () => {
    return apiRequest('/dashboard/summary');
  },
  getOverview: async () => {
    return apiRequest('/dashboard/overview');
  },
  getDashboardAlerts: async () => {
    return apiRequest('/dashboard/alerts');
  },
  getHighRiskPregnancies: async () => {
    return apiRequest('/dashboard/maternal/high-risk');
  },
  getOverdueImmunizations: async () => {
    return apiRequest('/dashboard/immunization/overdue');
  },
  getHighRiskNutrition: async () => {
    return apiRequest('/dashboard/nutrition/high-risk');
  },
  getLowStockMedicines: async () => {
    return apiRequest('/dashboard/medicines/low-stock');
  },
  getPatientReport: async () => {
    return apiRequest('/reports/patients');
  },
  getMaternalReport: async () => {
    return apiRequest('/reports/maternal');
  },
  getImmunizationReport: async () => {
    return apiRequest('/reports/immunization');
  },
  getNutritionReport: async () => {
    return apiRequest('/reports/nutrition');
  },
  getMedicineReport: async () => {
    return apiRequest('/reports/medicines');
  },
};

// ----------------- Patients API -----------------
export const patientApi = {
  getAll: async () => {
    return apiRequest('/patients');
  },
  getById: async (id) => {
    return apiRequest(`/patients/${id}`);
  },
  create: async (patient) => {
    return apiRequest('/patients', {
      method: 'POST',
      body: JSON.stringify(patient),
      headers: {
        'Content-Type': 'application/json',
      },
    });
  },
  update: async (id, patient) => {
    return apiRequest(`/patients/${id}`, {
      method: 'PUT',
      body: JSON.stringify(patient),
    });
  },
  delete: async (id) => {
    return apiRequest(`/patients/${id}`, {
      method: 'DELETE',
    });
  },
};

// ----------------- Maternal & Pregnancy API -----------------
export const maternalApi = {
  getAllPregnancies: async () => {
    return apiRequest('/pregnancies');
  },
  getPregnancyById: async (id) => {
    return apiRequest(`/pregnancies/${id}`);
  },
  createPregnancy: async (pregnancy) => {
    return apiRequest('/pregnancies', {
      method: 'POST',
      body: JSON.stringify(pregnancy),
    });
  },
  updatePregnancy: async (id, pregnancy) => {
    return apiRequest(`/pregnancies/${id}`, {
      method: 'PUT',
      body: JSON.stringify(pregnancy),
    });
  },
  deletePregnancy: async (id) => {
    return apiRequest(`/pregnancies/${id}`, {
      method: 'DELETE',
    });
  },
  recordVisit: async (pregnancyId, visit) => {
    return apiRequest(`/pregnancies/${pregnancyId}/visits`, {
      method: 'POST',
      body: JSON.stringify(visit),
    });
  },
};

// ----------------- Immunization API -----------------
export const immunizationApi = {
  getVaccines: async () => {
    return apiRequest('/vaccines');
  },
  getPatientImmunizations: async (patientId) => {
    return apiRequest(`/immunizations/patient/${patientId}`);
  },
  recordImmunization: async (record) => {
    return apiRequest('/immunizations', {
      method: 'POST',
      body: JSON.stringify(record),
    });
  },
  updateImmunization: async (id, record) => {
    return apiRequest(`/immunizations/${id}`, {
      method: 'PUT',
      body: JSON.stringify(record),
    });
  },
  deleteImmunization: async (id) => {
    return apiRequest(`/immunizations/${id}`, {
      method: 'DELETE',
    });
  },
  getUpcoming: async () => {
    return apiRequest('/immunizations/upcoming');
  },
  getOverdue: async () => {
    return apiRequest('/immunizations/overdue');
  },
};

// ----------------- Child Nutrition API -----------------
export const nutritionApi = {
  getAll: async () => {
    return apiRequest('/nutrition-records');
  },
  getById: async (id) => {
    return apiRequest(`/nutrition-records/${id}`);
  },
  getPatientRecords: async (patientId) => {
    return apiRequest(`/nutrition-records/patient/${patientId}`);
  },
  createRecord: async (record) => {
    return apiRequest('/nutrition-records', {
      method: 'POST',
      body: JSON.stringify(record),
    });
  },
  updateRecord: async (id, record) => {
    return apiRequest(`/nutrition-records/${id}`, {
      method: 'PUT',
      body: JSON.stringify(record),
    });
  },
  deleteRecord: async (id) => {
    return apiRequest(`/nutrition-records/${id}`, {
      method: 'DELETE',
    });
  },
};

// ----------------- Pharmacy & Medicine Inventory API -----------------
export const pharmacyApi = {
  getMedicines: async () => {
    return apiRequest('/medicines');
  },
  createMedicine: async (med) => {
    return apiRequest('/medicines', {
      method: 'POST',
      body: JSON.stringify(med),
    });
  },
  updateMedicine: async (id, med) => {
    return apiRequest(`/medicines/${id}`, {
      method: 'PUT',
      body: JSON.stringify(med),
    });
  },
  deleteMedicine: async (id) => {
    return apiRequest(`/medicines/${id}`, {
      method: 'DELETE',
    });
  },
  getBatches: async () => {
    return apiRequest('/medicine-batches');
  },
  receiveBatch: async (batch) => {
    return apiRequest('/medicine-batches', {
      method: 'POST',
      body: JSON.stringify(batch),
    });
  },
  dispenseStock: async (dispense) => {
    return apiRequest('/medicine-transactions/dispense', {
      method: 'POST',
      body: JSON.stringify(dispense),
    });
  },
  getLowStock: async () => {
    return apiRequest('/medicine-stock/low-stock');
  },
  getExpiringSoon: async () => {
    return apiRequest('/medicine-stock/expiring-soon');
  },
};

// ----------------- PHC & Users Management API -----------------
export const adminApi = {
  getPHCs: async () => {
    return apiRequest('/phcs');
  },
  createPHC: async (phc) => {
    return apiRequest('/phcs', {
      method: 'POST',
      body: JSON.stringify(phc),
    });
  },
  updatePHC: async (id, phc) => {
    return apiRequest(`/phcs/${id}`, {
      method: 'PUT',
      body: JSON.stringify({
        ...phc,
        block: phc.block || phc.district
      }),
    });
  },
  deletePHC: async (id) => {
    return apiRequest(`/phcs/${id}`, {
      method: 'DELETE',
    });
  },
  getUsers: async () => {
    return apiRequest('/users');
  },
  createUser: async (user) => {
    return apiRequest('/users', {
      method: 'POST',
      body: JSON.stringify(user),
    });
  },
  updateUser: async (id, user) => {
    return apiRequest(`/users/${id}`, {
      method: 'PUT',
      body: JSON.stringify(user),
    });
  },
  deleteUser: async (id) => {
    return apiRequest(`/users/${id}`, {
      method: 'DELETE',
    });
  },

  // Custom Roles & Permissions
  getRolesPermissions: async () => {
    return apiRequest('/roles');
  },
  createRolePermission: async (role) => {
    return apiRequest('/roles', {
      method: 'POST',
      body: JSON.stringify(role),
    });
  },
  updateRolePermission: async (id, role) => {
    return apiRequest(`/roles/${id}`, {
      method: 'PUT',
      body: JSON.stringify(role),
    });
  },
  deleteRolePermission: async (id) => {
    return apiRequest(`/roles/${id}`, {
      method: 'DELETE',
    });
  },

  // System Settings
  getSystemSettings: async () => {
    return apiRequest('/settings');
  },
  saveSystemSettings: async (settings) => {
    return apiRequest('/settings', {
      method: 'PUT',
      body: JSON.stringify(settings),
    });
  },

  // Audit Logs
  getAuditLogs: async () => {
    return apiRequest('/audit-logs');
  },
  purgeAuditLogs: async () => {
    return apiRequest('/audit-logs', {
      method: 'DELETE',
    });
  },

  // Admin Dashboard Statistics
  getAdminDashboardStats: async () => {
    return apiRequest('/admin-dashboard-stats');
  },
};

// ----------------- AI Decision Support API -----------------
export const aiApi = {
  getMaternalAIRisk: async (pregnancyId) => {
    return apiRequest(`/ai/maternal/${pregnancyId}/risk`);
  },
  getImmunizationAIRisk: async (patientId) => {
    return apiRequest(`/ai/immunization/${patientId}/risk`);
  },
  getNutritionAIRisk: async (patientId) => {
    return apiRequest(`/ai/nutrition/${patientId}/risk`);
  },
  getMedicineDemandForecast: async (medicineCode) => {
    return apiRequest(`/ai/medicine/${medicineCode}/forecast`);
  },
  getMedicineExpiryRisk: async (medicineCode) => {
    return apiRequest(`/ai/medicine/${medicineCode}/expiry-risk`);
  },
  getPatientAIOverview: async (patientId) => {
    return apiRequest(`/ai/patient/${patientId}/overview`);
  },
  getAIDashboardSummary: async () => {
    return apiRequest('/ai/dashboard/summary');
  },
  getPrioritizedVisits: async () => {
    return apiRequest('/ai/visits/prioritized');
  },
};

// ----------------- Priority Visits API -----------------
export const priorityVisitApi = {
  getAll: async () => {
    return apiRequest('/priority-visits');
  },
  getById: async (id) => {
    return apiRequest(`/priority-visits/${id}`);
  },
  create: async (visit) => {
    return apiRequest('/priority-visits', {
      method: 'POST',
      body: JSON.stringify(visit),
    });
  },
  update: async (id, visit) => {
    return apiRequest(`/priority-visits/${id}`, {
      method: 'PUT',
      body: JSON.stringify(visit),
    });
  },
  delete: async (id) => {
    return apiRequest(`/priority-visits/${id}`, {
      method: 'DELETE',
    });
  },
};

// ----------------- EHR Records API -----------------
export const ehrRecordApi = {
  getAll: async () => {
    return apiRequest('/ehr-records');
  },
  create: async (record) => {
    return apiRequest('/ehr-records', {
      method: 'POST',
      body: JSON.stringify(record),
    });
  },
  update: async (recordId, updateData) => {
    return apiRequest(`/ehr-records/${recordId}`, {
      method: 'PUT',
      body: JSON.stringify(updateData),
    });
  },
};

// ----------------- Households API -----------------
export const householdApi = {
  getAll: async () => {
    return apiRequest('/households');
  },
  getById: async (id) => {
    return apiRequest(`/households/${id}`);
  },
  create: async (hh) => {
    return apiRequest('/households', {
      method: 'POST',
      body: JSON.stringify(hh),
    });
  },
  update: async (id, hh) => {
    return apiRequest(`/households/${id}`, {
      method: 'PUT',
      body: JSON.stringify(hh),
    });
  },
  delete: async (id) => {
    return apiRequest(`/households/${id}`, {
      method: 'DELETE',
    });
  },
};

// ----------------- Medicine Issues API -----------------
export const medicineIssueApi = {
  getAll: async () => {
    return apiRequest('/medicine-issues');
  },
  getByPatientId: async (patientId) => {
    return apiRequest(`/medicine-issues/patient/${patientId}`);
  },
  create: async (record) => {
    return apiRequest('/medicine-issues', {
      method: 'POST',
      body: JSON.stringify(record),
    });
  },
  update: async (id, record) => {
    return apiRequest(`/medicine-issues/${id}`, {
      method: 'PUT',
      body: JSON.stringify(record),
    });
  },
  delete: async (id) => {
    return apiRequest(`/medicine-issues/${id}`, {
      method: 'DELETE',
    });
  },
};

// ----------------- Antenatal Visits API -----------------
export const visitApi = {
  getAll: async () => {
    return apiRequest('/antenatal-visits');
  },
  getById: async (id) => {
    return apiRequest(`/antenatal-visits/${id}`);
  },
  getByPregnancyId: async (pregnancyId) => {
    return apiRequest(`/pregnancies/${pregnancyId}/visits`);
  },
  create: async (pregnancyId, visit) => {
    return apiRequest(`/pregnancies/${pregnancyId}/visits`, {
      method: 'POST',
      body: JSON.stringify(visit),
    });
  },
  update: async (id, visit) => {
    return apiRequest(`/antenatal-visits/${id}`, {
      method: 'PUT',
      body: JSON.stringify(visit),
    });
  },
  delete: async (id) => {
    return apiRequest(`/antenatal-visits/${id}`, {
      method: 'DELETE',
    });
  },
};
