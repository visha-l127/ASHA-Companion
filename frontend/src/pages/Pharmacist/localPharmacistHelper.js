import { pharmacyApi, apiRequest } from '../../utils/apiClient.js';

const KEYS = {
  MEDICINES: 'pharm_medicines',
  BATCHES: 'pharm_batches',
  TRANSACTIONS: 'pharm_transactions',
  ALERTS: 'pharm_alerts',
  FORECASTS: 'pharm_forecasts',
  REQUESTS: 'pharm_requests',
};

const INITIAL_REQUESTS = [
  { id: 'REQ-101', requesterName: 'Sunita Sharma (ASHA)', requesterRole: 'ASHA Worker', medicineId: 'MED-002', medicineName: 'Iron Folic Acid', quantity: 300, priority: 'Urgent', requestDate: '2026-07-05', status: 'Pending', remarks: 'Monthly replenishment for Rampur village pregnant mothers', lastUpdated: '2026-07-05 10:30' },
  { id: 'REQ-102', requesterName: 'Sub-Center Khedi', requesterRole: 'Sub-Center Clinic', medicineId: 'MED-011', medicineName: 'ORS Sachets', quantity: 200, priority: 'Routine', requestDate: '2026-07-04', status: 'Approved', remarks: 'Summer diarrhea preparedness kit', lastUpdated: '2026-07-04 14:15' },
  { id: 'REQ-103', requesterName: 'Anjali Verma (ASHA)', requesterRole: 'ASHA Worker', medicineId: 'MED-004', medicineName: 'BCG Vaccine', quantity: 15, priority: 'Emergency', requestDate: '2026-07-06', status: 'Pending', remarks: 'Newborn immunization drive in Zone 3', lastUpdated: '2026-07-06 08:45' },
  { id: 'REQ-104', requesterName: 'Sub-Center Belora', requesterRole: 'Sub-Center Clinic', medicineId: 'MED-001', medicineName: 'Paracetamol 500mg', quantity: 500, priority: 'Routine', requestDate: '2026-07-02', status: 'Dispensed', remarks: 'Outpatient clinic stock', lastUpdated: '2026-07-03 11:00' }
];

export const initPharmacistLocalStorage = () => {
  if (!localStorage.getItem(KEYS.REQUESTS)) {
    localStorage.setItem(KEYS.REQUESTS, JSON.stringify(INITIAL_REQUESTS));
  }
};

// --- ALERT GENERATION ---
export const generateAndSaveAlerts = () => {
  // Handled dynamically
};

// --- MEDICINE CRUD ---
export const getMedicines = async () => {
  const [meds, stock] = await Promise.all([
    pharmacyApi.getMedicines(),
    apiRequest('/medicine-stock')
  ]);
  return meds.map(m => {
    const s = stock.find(st => String(st.medicineId) === String(m.id));
    return {
      id: String(m.id),
      name: m.name,
      category: m.category || 'Other',
      stock: s ? s.totalQuantity : 0,
      minThreshold: m.reorderLevel,
      unit: m.unit || 'Units',
      price: 1.0,
      lastUpdated: 'Just now'
    };
  });
};

export const saveMedicines = async (list) => {
  // No-op
};

export const addMedicine = async (med) => {
  const created = await pharmacyApi.createMedicine({
    name: med.name,
    code: med.name.toUpperCase().substring(0, 3) + '-' + Math.floor(100 + Math.random() * 900),
    category: med.category,
    unit: med.unit,
    reorderLevel: med.minThreshold
  });
  return {
    ...med,
    id: String(created.id),
    lastUpdated: new Date().toISOString().substring(0, 16)
  };
};

export const updateMedicine = async (id, updatedFields) => {
  const meds = await pharmacyApi.getMedicines();
  const existing = meds.find(m => String(m.id) === String(id));
  if (!existing) return;
  await pharmacyApi.updateMedicine(id, {
    name: updatedFields.name ?? existing.name,
    code: existing.code,
    category: updatedFields.category ?? existing.category,
    unit: updatedFields.unit ?? existing.unit,
    reorderLevel: updatedFields.minThreshold ?? existing.reorderLevel
  });
};

export const deleteMedicine = async (id) => {
  await pharmacyApi.deleteMedicine(id);
};

// --- BATCH CRUD ---
export const getBatches = async () => {
  const batches = await pharmacyApi.getBatches();
  const today = new Date();
  return batches.map(b => {
    const expiry = new Date(b.expiryDate);
    const timeDiff = expiry.getTime() - today.getTime();
    const daysDiff = Math.ceil(timeDiff / (1000 * 3600 * 24));
    let status = 'Active';
    if (daysDiff <= 0) status = 'Expired';
    else if (daysDiff <= 30) status = 'Near Expiry';

    return {
      id: String(b.id),
      medicineId: String(b.medicineId),
      medicineName: b.medicineName,
      batchNumber: b.batchNumber,
      quantity: b.quantity,
      manufactureDate: b.manufacturingDate || '2026-01-01',
      expiryDate: b.expiryDate,
      location: 'Shelf ' + (b.phcId || 'Default'),
      status,
      lastUpdated: 'Just now'
    };
  });
};

export const saveBatches = async (list) => {
  // No-op
};

export const addBatch = async (batch) => {
  const created = await pharmacyApi.receiveBatch({
    medicineId: Number(batch.medicineId),
    batchNumber: batch.batchNumber,
    quantity: batch.quantity,
    expiryDate: batch.expiryDate,
    manufacturingDate: batch.manufactureDate
  });
  return {
    ...batch,
    id: String(created.id),
    status: 'Active',
    lastUpdated: new Date().toISOString().substring(0, 16)
  };
};

export const updateBatch = async (id, updatedFields) => {
  if (updatedFields.quantity !== undefined) {
    const batches = await getBatches();
    const existing = batches.find(b => String(b.id) === String(id));
    if (!existing) return;
    const diff = updatedFields.quantity - existing.quantity;
    if (diff === 0) return;

    await apiRequest('/medicine-transactions/adjust', {
      method: 'POST',
      body: JSON.stringify({
        batchId: Number(id),
        transactionType: diff > 0 ? 'ADJUSTMENT_IN' : 'ADJUSTMENT_OUT',
        quantity: Math.abs(diff),
        reason: 'Manual adjustment from frontend'
      })
    });
  }
};

export const deleteBatch = async (id) => {
  const batches = await getBatches();
  const existing = batches.find(b => String(b.id) === String(id));
  if (!existing || existing.quantity <= 0) return;

  await apiRequest('/medicine-transactions/adjust', {
    method: 'POST',
    body: JSON.stringify({
      batchId: Number(id),
      transactionType: 'ADJUSTMENT_OUT',
      quantity: existing.quantity,
      reason: 'Batch deleted/discarded'
    })
  });
};

// --- STOCK TRANSACTIONS CRUD ---
export const getTransactions = async () => {
  const txs = await apiRequest('/medicine-transactions');
  return txs.map(t => {
    return {
      id: String(t.id),
      medicineId: 'N/A',
      medicineName: t.medicineName || 'Unknown Medicine',
      batchId: String(t.batchId),
      batchNumber: t.batchNumber || 'N/A',
      type: t.transactionType === 'INBOUND' || t.transactionType === 'ADJUSTMENT_IN' || t.transactionType === 'RECEIVED' ? 'Inbound' : 'Outbound',
      quantity: t.quantity,
      transactionDate: t.transactionTime ? t.transactionTime.replace('T', ' ').substring(0, 16) : 'N/A',
      reason: t.reason || 'N/A',
      performedBy: 'User ' + (t.performedByUserId || 'N/A')
    };
  });
};

export const addTransaction = async (tx) => {
  if (tx.type === 'Inbound') {
    if (tx.batchId) {
      await apiRequest('/medicine-transactions/adjust', {
        method: 'POST',
        body: JSON.stringify({
          batchId: Number(tx.batchId),
          transactionType: 'ADJUSTMENT_IN',
          quantity: tx.quantity,
          reason: tx.reason || 'Manual inbound adjustment'
        })
      });
    }
  } else {
    if (tx.batchId) {
      await pharmacyApi.dispenseStock({
        batchId: Number(tx.batchId),
        quantity: tx.quantity,
        reason: tx.reason || 'Manual outbound dispense'
      });
    }
  }
};

// --- ALERTS ---
export const getAlerts = async (
  prefetchedMedicines,
  prefetchedBatches
) => {
  const medicines = prefetchedMedicines || await getMedicines();
  const batches = prefetchedBatches || await getBatches();
  const alerts = [];
  const today = new Date();
  
  medicines.forEach(med => {
    if (med.stock === 0) {
      alerts.push({
        id: `ALT-SO-${med.id}`,
        type: 'Stockout',
        title: 'Stockout Alert: ' + med.name,
        message: `${med.name} is completely out of stock. Immediate replenishment required!`,
        severity: 'Critical',
        medicineId: med.id,
        dateGenerated: today.toISOString().substring(0, 10),
        resolved: false,
      });
    } else if (med.stock < med.minThreshold) {
      alerts.push({
        id: `ALT-SO-${med.id}`,
        type: 'Stockout',
        title: 'Low Stock Warning: ' + med.name,
        message: `${med.name} stock (${med.stock} ${med.unit}) is below the safe threshold of ${med.minThreshold}.`,
        severity: 'Warning',
        medicineId: med.id,
        dateGenerated: today.toISOString().substring(0, 10),
        resolved: false,
      });
    }
  });

  batches.forEach(batch => {
    const expiry = new Date(batch.expiryDate);
    const timeDiff = expiry.getTime() - today.getTime();
    const daysDiff = Math.ceil(timeDiff / (1000 * 3600 * 24));
    
    if (daysDiff <= 0) {
      alerts.push({
        id: `ALT-EXP-${batch.id}`,
        type: 'Expiry',
        title: 'Expired Batch: ' + batch.batchNumber,
        message: `Batch ${batch.batchNumber} of ${batch.medicineName} expired on ${batch.expiryDate}. Discard immediately!`,
        severity: 'Critical',
        medicineId: batch.medicineId,
        batchId: batch.id,
        dateGenerated: today.toISOString().substring(0, 10),
        resolved: false,
      });
    } else if (daysDiff <= 30) {
      alerts.push({
        id: `ALT-EXP-${batch.id}`,
        type: 'Expiry',
        title: 'Batch Expiring Soon: ' + batch.batchNumber,
        message: `Batch ${batch.batchNumber} of ${batch.medicineName} expires in ${daysDiff} days (${batch.expiryDate}).`,
        severity: 'Warning',
        medicineId: batch.medicineId,
        batchId: batch.id,
        dateGenerated: today.toISOString().substring(0, 10),
        resolved: false,
      });
    }
  });

  return alerts;
};

export const resolveAlert = async (id) => {
  // Local only resolution or no-op
};

// --- DEMAND FORECAST (MOCK ML DATA) ---
export const getDemandForecasts = async (
  prefetchedMedicines
) => {
  const medicines = prefetchedMedicines || await getMedicines();
  const today = new Date();
  const month = today.getMonth();
  
  return medicines.map(med => {
    let seasonalTrend = 'Stable';
    let multiplier = 1.0;
    
    if (med.category === 'Dehydration') {
      if (month >= 4 && month <= 8) {
        seasonalTrend = 'Rising';
        multiplier = 1.6;
      } else {
        seasonalTrend = 'Declining';
        multiplier = 0.8;
      }
    } else if (med.category === 'Antibiotic' || med.name.includes('Paracetamol')) {
      if ((month >= 6 && month <= 9) || (month >= 11 || month <= 1)) {
        seasonalTrend = 'Rising';
        multiplier = 1.4;
      } else {
        seasonalTrend = 'Stable';
        multiplier = 1.0;
      }
    } else if (med.category === 'Vaccine') {
      seasonalTrend = 'Stable';
      multiplier = 1.1;
    }
    
    const averageConsumption = Math.max(25, Math.floor(med.minThreshold * 0.7));
    const forecastedDemand = Math.floor(averageConsumption * multiplier);
    
    let estimatedOutDate = 'Safe';
    if (med.stock < forecastedDemand) {
      const daysLeft = Math.floor((med.stock / forecastedDemand) * 30);
      const estDate = new Date();
      estDate.setDate(estDate.getDate() + daysLeft);
      estimatedOutDate = estDate.toISOString().substring(0, 10);
    }
    
    return {
      medicineId: med.id,
      medicineName: med.name,
      currentStock: med.stock,
      forecastedDemandNextMonth: forecastedDemand,
      seasonalTrend,
      confidenceScore: 85 + (Number(med.id) % 10),
      estimatedOutDate,
      recommendedOrderQty: med.stock < med.minThreshold ? Math.floor(med.minThreshold * 1.5 - med.stock) : 0,
    };
  });
};

// --- MEDICINE REQUESTS ---
export const getRequests = () => {
  initPharmacistLocalStorage();
  const raw = localStorage.getItem(KEYS.REQUESTS);
  if (!raw) return INITIAL_REQUESTS;
  try {
    return JSON.parse(raw);
  } catch (e) {
    return INITIAL_REQUESTS;
  }
};

export const saveRequests = (list) => {
  localStorage.setItem(KEYS.REQUESTS, JSON.stringify(list));
};

export const addRequest = (req) => {
  const list = getRequests();
  const newReq = {
    ...req,
    id: `REQ-${Math.floor(100 + Math.random() * 900)}`,
    status: 'Pending',
    lastUpdated: new Date().toISOString().replace('T', ' ').substring(0, 16),
  };
  const updated = [newReq, ...list];
  saveRequests(updated);
  return newReq;
};

export const updateRequestStatus = async (
  id,
  status,
  batchId,
  remarks
) => {
  const list = getRequests();
  const req = list.find(r => r.id === id);
  if (!req) return;

  req.status = status;
  if (remarks) req.remarks = remarks;
  if (batchId) req.batchId = batchId;
  req.lastUpdated = new Date().toISOString().replace('T', ' ').substring(0, 16);

  if (status === 'Dispensed') {
    const batches = await getBatches();
    const activeBatches = batches.filter(b => b.medicineId === req.medicineId && b.status !== 'Expired' && b.quantity > 0);
    
    let targetBatch = activeBatches.find(b => b.id === batchId);
    if (!targetBatch && activeBatches.length > 0) {
      activeBatches.sort((a, b) => new Date(a.expiryDate).getTime() - new Date(b.expiryDate).getTime());
      targetBatch = activeBatches[0];
    }

    if (targetBatch) {
      const deductQty = Math.min(targetBatch.quantity, req.quantity);
      await updateBatch(targetBatch.id, { quantity: Math.max(0, targetBatch.quantity - deductQty) });
      
      await addTransaction({
        medicineId: req.medicineId,
        medicineName: req.medicineName,
        batchId: targetBatch.id,
        batchNumber: targetBatch.batchNumber,
        type: 'Outbound',
        quantity: req.quantity,
        reason: `Requisition fulfilled for ${req.requesterName} (${req.id})`,
        performedBy: 'Meera Deshmukh'
      });
    } else {
      const meds = await getMedicines();
      const med = meds.find(m => m.id === req.medicineId);
      if (med) {
        await updateMedicine(med.id, { stock: Math.max(0, med.stock - req.quantity) });
        await addTransaction({
          medicineId: req.medicineId,
          medicineName: req.medicineName,
          type: 'Outbound',
          quantity: req.quantity,
          reason: `Requisition fulfilled for ${req.requesterName} (${req.id})`,
          performedBy: 'Meera Deshmukh'
        });
      }
    }
  }

  saveRequests(list);
};
