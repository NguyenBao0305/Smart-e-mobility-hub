import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ApiClient, ApiError, ApiProtocolError, NetworkError, getAllPages } from '../src/api/client.ts';

const json = (value, status=200) => new Response(JSON.stringify(value), {status,headers:{'Content-Type':'application/json'}});
test('GET uses same-origin cookies and handles pagination', async () => {
  let call;
  const api = new ApiClient(async (url, init) => {call={url,init}; return json({items:[],page:0,size:10,totalElements:0,totalPages:0});});
  const result = await api.request('/occ/alerts');
  assert.equal(call.url,'/api/v1/occ/alerts'); assert.equal(call.init.credentials,'same-origin'); assert.deepEqual(result.items,[]);
});
test('admin lists include records beyond the first page', async () => {
  const calls=[];
  const api=new ApiClient(async url=>{
    calls.push(url);
    const page=Number(new URL(url,'http://localhost').searchParams.get('page'));
    return json({items:page===0?Array.from({length:100},(_,id)=>({id})):[{id:100}],page,size:100,totalElements:101,totalPages:2});
  });
  const result=await getAllPages(api,'/admin/users',{keyword:'owner'});
  assert.equal(result.items.length,101);
  assert.equal(result.items[100].id,100);
  assert.match(calls[1],/keyword=owner&page=1&size=100/);
});
test('writes fetch CSRF, send it with JSON, and refresh after login', async () => {
  const calls=[]; const api=new ApiClient(async (url, init) => { calls.push({url,init}); return url.endsWith('/csrf')?json({token:'token',headerName:'X-CSRF-TOKEN'}):json({ok:true}); });
  await api.request('/auth/login',{method:'POST',body:{email:'demo',password:'demo'}});
  await api.request('/occ/dispatch-orders',{method:'POST',body:{commandId:'abc'}});
  assert.deepEqual(calls.map(x=>x.url), ['/api/v1/auth/csrf','/api/v1/auth/login','/api/v1/auth/csrf','/api/v1/occ/dispatch-orders']);
  assert.equal(calls[3].init.headers.get('X-CSRF-TOKEN'),'token'); assert.equal(calls[3].init.headers.get('Content-Type'),'application/json');
});
test('conflicts are returned to the caller without retrying the write', async () => {
  let calls=0; const api=new ApiClient(async url=>{calls++;return url.endsWith('/csrf')?json({token:'t',headerName:'X-CSRF-TOKEN'}):json({code:'STALE',message:'Phiên bản cũ'},409)});
  await assert.rejects(api.request('/admin/hubs/1',{method:'PUT',body:{expectedVersion:1}}),e=>e instanceof ApiError&&e.status===409&&e.details.code==='STALE'); assert.equal(calls,2);
});
test('401 clears CSRF and 204 logout is accepted', async () => {
  let calls=[]; let unauthorized=true; const api=new ApiClient(async url=>{calls.push(url);if(url.endsWith('/csrf'))return json({token:'t',headerName:'X-CSRF-TOKEN'});if(unauthorized){unauthorized=false;return json({message:'Hết phiên'},401)}return new Response(null,{status:204})});
  await assert.rejects(api.request('/auth/logout',{method:'POST'}),e=>e instanceof ApiError&&e.status===401); await api.request('/auth/logout',{method:'POST'}); assert.equal(calls.filter(x=>x.endsWith('/csrf')).length,2);
});
test('rejects malformed CSRF, invalid paths and network failures', async () => {
  const bad=new ApiClient(async()=>json({})); await assert.rejects(bad.request('/demo/events',{method:'POST'}),ApiProtocolError); await assert.rejects(bad.request('//example.com'),ApiProtocolError);
  const offline=new ApiClient(async()=>{throw new TypeError('offline')}); await assert.rejects(offline.request('/occ/alerts'),NetworkError);
});
test('shared fetcher invalidates CSRF across ApiClient instances on logout and login', async () => {
  let activeToken = 'csrf-user-a';
  const calls = [];
  const sharedFetch = async (url, init) => {
    calls.push({ url, token: init.headers?.get?.('X-CSRF-TOKEN') });
    if (url.endsWith('/csrf')) return json({ token: activeToken, headerName: 'X-CSRF-TOKEN' });
    if (url.endsWith('/auth/logout')) {
      activeToken = 'csrf-anon';
      return new Response(null, { status: 204 });
    }
    if (url.endsWith('/auth/login')) {
      activeToken = 'csrf-user-b';
      return json({ userId: 2, role: 'Student' });
    }
    if (init.headers.get('X-CSRF-TOKEN') !== activeToken) {
      return json({ code: 'CSRF_INVALID', message: 'CSRF không hợp lệ' }, 403);
    }
    return json({ ok: true });
  };

  const catalogApi = new ApiClient(sharedFetch);
  const tripsApi = new ApiClient(sharedFetch);
  const authApi = new ApiClient(sharedFetch);

  await catalogApi.request('/trips/pickup', { method: 'POST', body: { vehicleCode: 'E-001' } });
  await tripsApi.request('/trips/return', { method: 'POST', body: { tripId: 1 } });
  await authApi.request('/auth/logout', { method: 'POST' });
  await authApi.request('/auth/login', { method: 'POST', body: { email: 'b@school.example', password: 'pw' } });
  await catalogApi.request('/trips/pickup', { method: 'POST', body: { vehicleCode: 'E-001' } });

  const pickupCalls = calls.filter(c => c.url.endsWith('/trips/pickup'));
  assert.deepEqual(pickupCalls.map(c => c.token), ['csrf-user-a', 'csrf-user-b']);
  assert.equal(calls.filter(c => c.url.endsWith('/csrf')).length, 3);
});
test('retries once on 403 CSRF_INVALID but does not retry on 403 FORBIDDEN', async () => {
  let tokenVersion = 1;
  let staleRejected = false;
  const retryCalls = [];
  const api = new ApiClient(async (url, init) => {
    retryCalls.push({ url, token: init.headers?.get?.('X-CSRF-TOKEN') });
    if (url.endsWith('/csrf')) return json({ token: `t-${tokenVersion}`, headerName: 'X-CSRF-TOKEN' });
    if (!staleRejected) {
      staleRejected = true;
      tokenVersion = 2;
      return json({ code: 'CSRF_INVALID', message: 'CSRF không hợp lệ' }, 403);
    }
    return json({ ok: true });
  });

  const res = await api.request('/trips/pickup', { method: 'POST', body: { vehicleCode: 'E-001' } });
  assert.deepEqual(res, { ok: true });
  assert.deepEqual(
    retryCalls.map(c => `${c.url}:${c.token ?? ''}`),
    ['/api/v1/auth/csrf:', '/api/v1/trips/pickup:t-1', '/api/v1/auth/csrf:', '/api/v1/trips/pickup:t-2']
  );

  let forbiddenAttempts = 0;
  const forbiddenApi = new ApiClient(async url => {
    if (url.endsWith('/csrf')) return json({ token: 't-ok', headerName: 'X-CSRF-TOKEN' });
    forbiddenAttempts++;
    return json({ code: 'FORBIDDEN', message: 'Không có quyền' }, 403);
  });
  await assert.rejects(
    forbiddenApi.request('/trips/pickup', { method: 'POST', body: { vehicleCode: 'E-001' } }),
    e => e instanceof ApiError && e.status === 403 && e.details?.code === 'FORBIDDEN'
  );
  assert.equal(forbiddenAttempts, 1);
});
