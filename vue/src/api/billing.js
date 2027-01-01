import request from './request'

// ============================================================================
// 班型套餐（公开 & 驾校/管理员管理）
// ============================================================================

export function fetchPublicPackages(params = {}, config = {}) {
  return request.get('/packages/public', { ...config, params })
}

export function fetchPublicPackageDetail(id, config = {}) {
  return request.get(`/packages/public/${id}`, config)
}

export function fetchBillingPackages(params = {}, config = {}) {
  return request.get('/billing/packages', { ...config, params })
}

export function createBillingPackage(data, config = {}) {
  return request.post('/billing/packages', data, config)
}

export function updateBillingPackage(id, data, config = {}) {
  return request.put(`/billing/packages/${id}`, data, config)
}

export function updateBillingPackageStatus(id, status, config = {}) {
  return request.put(`/billing/packages/${id}/status`, { status }, config)
}

export function deleteBillingPackage(id, config = {}) {
  return request.delete(`/billing/packages/${id}`, config)
}

// ============================================================================
// 电子培训协议模板 & 签署快照预览/归档下载
// ============================================================================

export function fetchAgreementTemplates(params = {}, config = {}) {
  return request.get('/billing/agreement-templates', { ...config, params })
}

export function createAgreementTemplate(data, config = {}) {
  return request.post('/billing/agreement-templates', data, config)
}

export function updateAgreementTemplate(id, data, config = {}) {
  return request.put(`/billing/agreement-templates/${id}`, data, config)
}

export function fetchAgreementDetail(id, config = {}) {
  return request.get(`/agreements/${id}`, config)
}

export function downloadAgreementArchive(id, config = {}) {
  return request.get(`/agreements/${id}/archive`, {
    ...config,
    responseType: 'blob',
  })
}

// ============================================================================
// 学费选班下单与订单查询
// ============================================================================

export function createTuitionOrder(data, config = {}) {
  return request.post('/billing/orders', data, config)
}

export function fetchTuitionOrders(params = {}, config = {}) {
  return request.get('/billing/orders', { ...config, params })
}

export function fetchTuitionOrderDetail(id, config = {}) {
  return request.get(`/billing/orders/${id}`, config)
}

export function cancelTuitionOrder(id, config = {}) {
  return request.post(`/billing/orders/${id}/cancel`, null, config)
}

// ============================================================================
// 支付发起、状态同步、本地安全沙箱收银台 & 管理员对账
// ============================================================================

export function launchBillPayment(billId, data = { channel: 'PC_PAGE' }, config = {}) {
  return request.post(`/billing/bills/${billId}/pay`, data, config)
}

export function syncBillPaymentStatus(billId, config = {}) {
  return request.post(`/billing/bills/${billId}/sync-status`, null, config)
}

export function fetchMockCashierInfo(params, config = {}) {
  return request.get('/payments/mock-cashier/info', {
    skipAuth: true,
    skipUnauthorizedRedirect: true,
    ...config,
    params,
  })
}

export function confirmMockCashier(data, config = {}) {
  return request.post('/payments/mock-cashier/confirm', data, {
    skipAuth: true,
    skipUnauthorizedRedirect: true,
    ...config,
  })
}

export function runBillingReconcile(config = {}) {
  return request.post('/billing/reconcile/run', null, config)
}

// ============================================================================
// 原路退款申请、审批、失败重试与撤销
// ============================================================================

export function createRefundRequest(data, config = {}) {
  return request.post('/billing/refunds', data, config)
}

export function fetchRefundRequests(params = {}, config = {}) {
  return request.get('/billing/refunds', { ...config, params })
}

export function reviewRefundRequest(id, data, config = {}) {
  return request.put(`/billing/refunds/${id}/review`, data, config)
}

export function retryRefundRequest(id, config = {}) {
  return request.post(`/billing/refunds/${id}/retry`, null, config)
}

export function cancelRefundRequest(id, config = {}) {
  return request.post(`/billing/refunds/${id}/cancel`, null, config)
}

// ============================================================================
// 校级虚拟分账台账与管理员批量结算
// ============================================================================

export function fetchSchoolLedger(params = {}, config = {}) {
  return request.get('/billing/ledger', { ...config, params })
}

export function fetchSchoolLedgerSummary(params = {}, config = {}) {
  return request.get('/billing/ledger/summary', { ...config, params })
}

export function settleSchoolLedger(data, config = {}) {
  return request.post('/billing/ledger/settle', data, config)
}
