import React, { createContext, useContext, useState, useEffect } from 'react';
import { authApi } from '../utils/apiClient';
import { loadDemoAuthDeps, loadDemoHelper } from '../utils/demoBridge';

const mapBackendRole = (role) => {
  const lower = (role || '').toLowerCase();
  if (lower.includes('admin')) return 'admin';
  if (lower.includes('sup')) return 'supervisor';
  if (lower.includes('phar')) return 'pharmacist';
  return 'asha';
};

const AuthContext = createContext(undefined);

export const AuthProvider = ({ children }) => {
  const [user, setUser] = useState(null);
  const [token, setToken] = useState(null);
  const [isLoading, setIsLoading] = useState(true);
  const [records, setRecords] = useState([]);
  const [networkStatus, setLocalNetworkStatus] = useState('online');
  const [lastSyncTime, setLastSyncTime] = useState(null);
  const [isSyncing, setIsSyncing] = useState(false);

  // Initialize Auth from JWT token & Records on mount
  useEffect(() => {
    let cancelled = false;

    async function initAuth() {
      setIsLoading(true);
      try {
        const savedToken = sessionStorage.getItem('asha_ehr_token') || localStorage.getItem('asha_ehr_token');
        const savedUserStr = sessionStorage.getItem('asha_ehr_user') || localStorage.getItem('asha_ehr_user');

        if (import.meta.env.VITE_DEMO_MODE === 'true') {
          const demo = await loadDemoAuthDeps();
          if (cancelled || !demo) return;
          demo.helper.initializeLocalStorage();

          if (savedToken && savedUserStr) {
            try {
              const parsedUser = JSON.parse(savedUserStr);
              setUser(parsedUser);
              setToken(savedToken);
            } catch {
              setUser(null);
              setToken(null);
            }
          } else if (savedToken) {
            const { valid, payload } = demo.jwt.verifyToken(savedToken);
            if (valid && payload) {
              const allUsers = demo.helper.getAdminUsers();
              const validUser = allUsers.find(
                (u) => u.id === payload.id || u.email.toLowerCase() === payload.email.toLowerCase() || u.username.toLowerCase() === payload.username?.toLowerCase()
              );

              if (validUser && validUser.status === 'active') {
                const activeUser = {
                  id: validUser.id,
                  name: validUser.name,
                  email: validUser.email,
                  role: validUser.role,
                  location: validUser.location || 'PHC Context',
                  facilityName: validUser.facilityName || 'Health Center',
                  facilityId: validUser.facilityId,
                  status: validUser.status,
                  avatarUrl: validUser.avatarUrl || undefined,
                  mustChangePassword: !!validUser.mustChangePassword,
                };
                setUser(activeUser);
                setToken(savedToken);
              }
            }
          }

          const savedRecords = localStorage.getItem('asha_ehr_records');
          let initialList = demo.mockData.INITIAL_RECORDS;
          if (savedRecords) {
            try {
              initialList = JSON.parse(savedRecords);
            } catch {
              initialList = demo.mockData.INITIAL_RECORDS;
            }
          }

          const mergedRecords = syncLocalAshaToCentral(initialList);
          setRecords(mergedRecords);
          localStorage.setItem('asha_ehr_records', JSON.stringify(mergedRecords));
        } else {
          if (savedToken && savedUserStr) {
            try {
              const parsedUser = JSON.parse(savedUserStr);
              setUser(parsedUser);
              setToken(savedToken);
            } catch {
              setUser(null);
              setToken(null);
            }
          } else if (savedToken && !savedUserStr) {
            localStorage.removeItem('asha_ehr_token');
            sessionStorage.removeItem('asha_ehr_token');
          }

          const savedRecords = localStorage.getItem('asha_ehr_records');
          if (savedRecords) {
            try {
              const parsed = JSON.parse(savedRecords);
              if (Array.isArray(parsed)) {
                setRecords(parsed);
              }
            } catch {
              setRecords([]);
            }
          }
        }

        const savedNetwork = localStorage.getItem('asha_ehr_network');
        if (savedNetwork) {
          setLocalNetworkStatus(savedNetwork);
        }

        const savedSyncTime = localStorage.getItem('asha_ehr_sync_time');
        if (savedSyncTime) {
          setLastSyncTime(savedSyncTime);
        }
      } finally {
        if (!cancelled) {
          setIsLoading(false);
        }
      }
    }

    initAuth();
    return () => {
      cancelled = true;
    };
  }, []);

  // Synchronize network status with browser network status automatically
  useEffect(() => {
    const handleNetworkChange = () => {
      if (!navigator.onLine) {
        setLocalNetworkStatus('offline');
        localStorage.setItem('asha_ehr_network', 'offline');
      } else {
        const conn = navigator.connection;
        if (conn && (conn.effectiveType === '2g' || conn.effectiveType === 'slow-2g')) {
          setLocalNetworkStatus('poor');
          localStorage.setItem('asha_ehr_network', 'poor');
        } else {
          setLocalNetworkStatus('online');
          localStorage.setItem('asha_ehr_network', 'online');
        }
      }
    };

    window.addEventListener('online', handleNetworkChange);
    window.addEventListener('offline', handleNetworkChange);
    
    // Initial check
    handleNetworkChange();

    const conn = navigator.connection;
    if (conn) {
      conn.addEventListener('change', handleNetworkChange);
    }

    return () => {
      window.removeEventListener('online', handleNetworkChange);
      window.removeEventListener('offline', handleNetworkChange);
      if (conn) {
        conn.removeEventListener('change', handleNetworkChange);
      }
    };
  }, []);

  const login = async (identifier, password, rememberMe = false) => {
    setIsLoading(true);
    try {
      // Clear previous user session information completely
      setUser(null);
      setToken(null);
      localStorage.removeItem('asha_ehr_user');
      sessionStorage.removeItem('asha_ehr_user');
      localStorage.removeItem('asha_ehr_token');
      sessionStorage.removeItem('asha_ehr_token');

      const trimmedIdentifier = identifier.trim();
      if (!trimmedIdentifier || !password) {
        throw new Error('Username/Email and Password are required.');
      }

      // Try Live Backend API First
      try {
        const backendRes = await authApi.login({
          username: trimmedIdentifier,
          password: password,
        });

        if (backendRes && backendRes.token) {
          const userRole = mapBackendRole(backendRes.user.role);

          // Phase 3.23: the backend flag is authoritative in live mode.
          // The demo-mode local directory is only a fallback for demo
          // sessions where the backend response carries no flag.
          let mustChange = !!backendRes.user.mustChangePassword;
          if (backendRes.user.mustChangePassword === undefined
              && import.meta.env.VITE_DEMO_MODE === 'true') {
            const helper = await loadDemoHelper();
            const allLocalUsers = helper ? helper.getAdminUsers() : [];
            const matchedLocal = allLocalUsers.find(
              (u) => (u.username && u.username.toLowerCase() === backendRes.user.username.toLowerCase()) || u.email.toLowerCase() === backendRes.user.username.toLowerCase()
            );
            mustChange = matchedLocal ? !!matchedLocal.mustChangePassword : false;
          }

          const loggedUser = {
            id: String(backendRes.user.id),
            name: backendRes.user.name || backendRes.user.username,
            email: backendRes.user.username.includes('@') ? backendRes.user.username : `${backendRes.user.username}@ashacompanion.org`,
            role: userRole,
            location: backendRes.user.phcId || 'PHC Primary Care',
            facilityName: backendRes.user.phcId ? `PHC ${backendRes.user.phcId}` : 'Main District Center',
            facilityId: backendRes.user.phcId,
            status: 'active',
            mustChangePassword: mustChange,
          };

          setUser(loggedUser);
          setToken(backendRes.token);

          if (rememberMe) {
            localStorage.setItem('asha_ehr_token', backendRes.token);
            localStorage.setItem('asha_ehr_user', JSON.stringify(loggedUser));
          } else {
            sessionStorage.setItem('asha_ehr_token', backendRes.token);
            sessionStorage.setItem('asha_ehr_user', JSON.stringify(loggedUser));
          }

          return {
            success: true,
            role: userRole,
            token: backendRes.token,
            mustChangePassword: mustChange,
          };
        }
      } catch (backendErr) {
        const isDemoMode = import.meta.env.VITE_DEMO_MODE === 'true';
        const isNetworkError =
          !backendErr.message ||
          backendErr.message.includes('Failed to fetch') ||
          backendErr.message.includes('NetworkError');

        // Never fall back to localStorage auth in live (non-demo) mode
        if (!isDemoMode) {
          if (isNetworkError) {
            throw new Error('Unable to reach the backend server. Please check your connection and try again.');
          }
          throw backendErr;
        }

        // In Demo Mode only, surface non-network errors directly
        if (!isNetworkError) {
          throw backendErr;
        }
        console.warn('Demo mode mock auth unavailable, falling back to local storage auth:', backendErr);
      }

      if (import.meta.env.VITE_DEMO_MODE !== 'true') {
        throw new Error('Authentication service did not return a valid session token.');
      }

      // Demo Mode only fallback: Search credentials matching email or username from stored user directory
      const demo = await loadDemoAuthDeps();
      if (!demo) {
        throw new Error('Demo authentication dependencies could not be loaded.');
      }
      const users = demo.helper.getAdminUsers();
      const matched = users.find(
        (u) => u.email.toLowerCase() === trimmedIdentifier.toLowerCase() || (u.username && u.username.toLowerCase() === trimmedIdentifier.toLowerCase())
      );

      if (!matched) {
        throw new Error('Invalid username/email or password.');
      }

      if (matched.status === 'inactive') {
        throw new Error('Your account status is currently suspended. Please contact your administrator.');
      }

      const isPasswordCorrect = demo.security.verifyPassword(password, matched.password);
      if (!isPasswordCorrect) {
        throw new Error('Invalid username/email or password.');
      }

      const userRole = matched.role;
      const issuedToken = demo.jwt.generateToken({
        id: matched.id,
        name: matched.name,
        username: matched.username,
        email: matched.email,
        role: userRole,
        facilityId: matched.facilityId,
        facilityName: matched.facilityName,
        location: matched.location,
      });

      const loggedUser = {
        id: matched.id,
        name: matched.name,
        email: matched.email,
        role: userRole,
        location: matched.location || 'PHC Context',
        facilityName: matched.facilityName || 'Health Center',
        facilityId: matched.facilityId,
        status: matched.status,
        mustChangePassword: !!matched.mustChangePassword,
      };

      setUser(loggedUser);
      setToken(issuedToken);

      if (rememberMe) {
        localStorage.setItem('asha_ehr_token', issuedToken);
        localStorage.setItem('asha_ehr_user', JSON.stringify(loggedUser));
      } else {
        sessionStorage.setItem('asha_ehr_token', issuedToken);
        sessionStorage.setItem('asha_ehr_user', JSON.stringify(loggedUser));
      }

      return {
        success: true,
        role: userRole,
        token: issuedToken,
        mustChangePassword: !!matched.mustChangePassword,
      };
    } catch (err) {
      console.error('Login error:', err);
      throw err;
    } finally {
      setIsLoading(false);
    }
  };

  const updateUserPassword = async (newPassword, oldPassword) => {
    if (!user) throw new Error('No authenticated user session found.');
    if (!oldPassword || !oldPassword.trim()) {
      throw new Error('Current or temporary password is required.');
    }

    try {
      // Sync new password to Spring Boot backend Oracle DB via authApi.changePassword
      let backendFreshToken = null;
      try {
        const changeRes = await authApi.changePassword({ oldPassword, newPassword });
        // Phase 3.23: the old token may still carry mustChangePassword=true,
        // which every backend service enforces. The change-password response
        // carries a fresh token without that claim; it must replace the
        // stored one or the user stays locked to the password screen.
        if (changeRes && changeRes.token) {
          backendFreshToken = changeRes.token;
        }
      } catch (backendErr) {
        console.error('Backend password update error:', backendErr);
        throw new Error(backendErr?.message || 'Failed to update password on server.');
      }

      const updatedUser = {
        ...user,
        mustChangePassword: false,
      };

      let newToken = backendFreshToken || token;
      // Only update local demo user directory and mint a local demo token when running in Demo Mode
      if (import.meta.env.VITE_DEMO_MODE === 'true') {
        const demo = await loadDemoAuthDeps();
        if (demo) {
          const allUsers = demo.helper.getAdminUsers();
          const userIdent = user.email ? (user.email.includes('@') ? user.email.split('@')[0].toLowerCase() : user.email.toLowerCase()) : '';
          const index = allUsers.findIndex(
            (u) => u.id === user.id ||
                   (u.email && u.email.toLowerCase() === user.email.toLowerCase()) ||
                   (u.username && u.username.toLowerCase() === userIdent) ||
                   (u.name && u.name.toLowerCase() === user.name.toLowerCase())
          );

          if (index !== -1) {
            allUsers[index].password = demo.security.hashPassword(newPassword);
            allUsers[index].mustChangePassword = false;
            allUsers[index].isActivated = true;
            demo.helper.saveAdminUsers(allUsers);
          }

          const { valid } = token ? demo.jwt.verifyToken(token) : { valid: false };
          if (!token || valid) {
            newToken = demo.jwt.generateToken({
              id: updatedUser.id,
              name: updatedUser.name,
              username: (index !== -1 && allUsers[index].username) ? allUsers[index].username : updatedUser.email,
              email: updatedUser.email,
              role: updatedUser.role,
              facilityId: updatedUser.facilityId,
              facilityName: updatedUser.facilityName,
              location: updatedUser.location,
            });
          }
        }
      }

      setUser(updatedUser);
      setToken(newToken);

      if (localStorage.getItem('asha_ehr_token')) {
        localStorage.setItem('asha_ehr_token', newToken);
        localStorage.setItem('asha_ehr_user', JSON.stringify(updatedUser));
      } else {
        sessionStorage.setItem('asha_ehr_token', newToken);
        sessionStorage.setItem('asha_ehr_user', JSON.stringify(updatedUser));
      }

      return true;
    } catch (err) {
      console.error('Error updating password:', err);
      throw new Error(err.message || 'An error occurred while saving your new password. Please try again.');
    }
  };

  const logout = () => {
    setUser(null);
    setToken(null);
    localStorage.removeItem('asha_ehr_user');
    sessionStorage.removeItem('asha_ehr_user');
    localStorage.removeItem('asha_ehr_token');
    sessionStorage.removeItem('asha_ehr_token');
    sessionStorage.clear();
  };

  const setNetworkStatus = (status) => {
    setLocalNetworkStatus(status);
    localStorage.setItem('asha_ehr_network', status);
  };

  const syncPendingRecords = async () => {
    if (networkStatus === 'offline') {
      throw new Error('Cannot sync while offline. Please connect to internet.');
    }
    
    setIsSyncing(true);
    // Simulate latency based on connection status (poor vs online)
    const delay = networkStatus === 'poor' ? 3000 : 1000;
    
    await new Promise((resolve) => setTimeout(resolve, delay));

    const updatedRecords = records.map((rec) => {
      if (rec.status === 'pending' || rec.status === 'failed') {
        // If poor internet, some syncs might fail or take time. Let's make it successfully sync for demonstration
        return { ...rec, status: 'synced', lastUpdated: new Date().toISOString().replace('T', ' ').substring(0, 16) };
      }
      return rec;
    });

    setRecords(updatedRecords);
    localStorage.setItem('asha_ehr_records', JSON.stringify(updatedRecords));
    
    const nowStr = new Date().toLocaleString();
    setLastSyncTime(nowStr);
    localStorage.setItem('asha_ehr_sync_time', nowStr);
    setIsSyncing(false);
  };

  // Helper to merge local ASHA records into central SyncRecord array
  function syncLocalAshaToCentral(existingEhrRecords) {
    const map = new Map();
    existingEhrRecords.forEach((r) => map.set(r.id, r));

    const syncKeys = [
      { key: 'asha_visits', type: 'ncd_screening' },
      { key: 'asha_maternal', type: 'maternal' },
      { key: 'asha_immunization', type: 'child_immunization' },
      { key: 'asha_nutrition', type: 'general' },
    ];

    syncKeys.forEach(({ key, type }) => {
      const raw = localStorage.getItem(key);
      if (raw) {
        try {
          const items = JSON.parse(raw);
          items.forEach((item) => {
            if (!item.id) return;
            const existing = map.get(item.id);
            const rec = {
              id: item.id,
              patientName: item.patientName || item.name || 'Unknown Patient',
              patientAge: existing?.patientAge || item.patientAge || item.age || 28,
              patientGender: existing?.patientGender || item.patientGender || item.gender || 'F',
              village: item.village || 'Madukkarai',
              phcFacility: item.phcFacility || 'Madukkarai PHC',
              status: item.status || 'synced',
              lastUpdated: item.lastUpdated || item.visitDate || new Date().toISOString(),
              diagnosis: item.purpose ? `Visit: ${item.purpose}` : item.vaccineName ? `Vaccine: ${item.vaccineName}` : item.weightForAgeStatus ? `Nutrition: ${item.weightForAgeStatus}` : 'Health Record',
              treatment: item.referralNeeded ? `Referred to ${item.referralFacility || 'PHC'}` : item.dosageInstructions || 'Routine Field Care',
              workerId: item.workerId || 'asha-01',
              type,
              verificationStatus: existing?.verificationStatus || item.verificationStatus || 'pending',
              verifiedBy: existing?.verifiedBy || item.verifiedBy,
              verifiedAt: existing?.verifiedAt || item.verifiedAt,
              correctionNote: existing?.correctionNote || item.correctionNote,
              data: item,
            };
            map.set(item.id, rec);
          });
        } catch (e) {
          // Ignore parse error
        }
      }
    });

    return Array.from(map.values());
  }

  const addNewRecord = (newRec) => {
    const freshRecord = {
      ...newRec,
      id: `REC-${crypto.randomUUID()}`,
      status: networkStatus === 'online' ? 'synced' : 'pending',
      lastUpdated: new Date().toISOString().replace('T', ' ').substring(0, 16),
      workerId: user?.id || 'asha-01'
    };

    const newRecordsList = [freshRecord, ...records];
    setRecords(newRecordsList);
    localStorage.setItem('asha_ehr_records', JSON.stringify(newRecordsList));
  };

  const updateRecordVerification = (recordId, verificationStatus, verifiedBy, note) => {
    const verifierName = verifiedBy || user?.name || 'PHC Supervisor';
    const nowIso = new Date().toISOString().replace('T', ' ').substring(0, 16);

    const updated = records.map((r) => {
      if (r.id === recordId) {
        return {
          ...r,
          verificationStatus,
          verifiedBy: verifierName,
          verifiedAt: nowIso,
          correctionNote: note || r.correctionNote,
        };
      }
      return r;
    });
    setRecords(updated);
    localStorage.setItem('asha_ehr_records', JSON.stringify(updated));

    // Propagate verification status back to individual module storage keys so ASHA sees it
    const moduleKeys = ['asha_visits', 'asha_maternal', 'asha_immunization', 'asha_nutrition', 'asha_patients'];
    moduleKeys.forEach((key) => {
      const raw = localStorage.getItem(key);
      if (raw) {
        try {
          const list = JSON.parse(raw);
          let changed = false;
          const updatedList = list.map((item) => {
            if (item.id === recordId) {
              changed = true;
              return {
                ...item,
                verificationStatus,
                verifiedBy: verifierName,
                verifiedAt: nowIso,
                correctionNote: note || item.correctionNote,
              };
            }
            return item;
          });
          if (changed) {
            localStorage.setItem(key, JSON.stringify(updatedList));
          }
        } catch (e) {
          // Ignore
        }
      }
    });
  };

  // Listen for force logout event on expired token/401 API responses
  useEffect(() => {
    const handleForceLogout = () => {
      logout();
    };
    window.addEventListener('auth_logout', handleForceLogout);
    return () => {
      window.removeEventListener('auth_logout', handleForceLogout);
    };
  }, []);

  const pendingCount = records.filter((r) => r.status === 'pending').length;
  const syncedCount = records.filter((r) => r.status === 'synced').length;
  const failedCount = records.filter((r) => r.status === 'failed').length;

  const syncStats = {
    pendingCount,
    syncedCount,
    failedCount,
    lastSyncTime,
    networkStatus
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        role: user ? user.role : null,
        token,
        isAuthenticated: !!user,
        isLoading,
        networkStatus,
        syncStats,
        records,
        login,
        updateUserPassword,
        logout,
        setNetworkStatus,
        syncPendingRecords,
        addNewRecord,
        updateRecordVerification
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (context === undefined) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
