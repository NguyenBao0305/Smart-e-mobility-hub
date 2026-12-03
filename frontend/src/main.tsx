import React, { useState, useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, NavLink, Navigate, Route, Routes, useNavigate, useParams } from 'react-router-dom';
import './styles/style.css';
import { IoTMonitorPage, LoginPage, RegisterPage, StudentPortal as StudentPage } from './pages';
import {
  RequireAuth,
  RequireStaff,
  RootRedirect,
  IconCar,
  IconCharging,
  IconCheck,
  IconDispatch,
  IconHub,
  IconIncident,
  IconLogOut,
  IconOverview,
  IconResources,
  IconSimulation,
  IconUser,
  IconUsers
} from './components/common';
import {
  RealOverviewCards,
  RealMonitoring,
  RealAssistedReturns,
  RealDispatch,
  RealIncidents,
  RealCharging,
  RealSimulation
} from './components/occ';
import {
  RealHubs,
  RealResources,
  RealUsers
} from './components/admin';
import { ApiClient } from './api/client';

const api = new ApiClient();

interface StaffInfo {
  id?: number;
  fullName: string;
  role: string;
  email?: string;
}

const StaffContext = React.createContext<{ user: StaffInfo; isAdmin: boolean }>({
  user: { fullName: '', role: '' },
  isAdmin: false
});

interface ScreenDef {
  id: string;
  legacyId: string;
  portal: 'occ' | 'admin';
  path: string;
  title: string;
  desc: string;
  icon: typeof IconOverview;
}

const screens: ScreenDef[] = [
  { id: 'overview', legacyId: 'o01', portal: 'occ', path: '/occ/overview', title: 'Tổng quan vận hành', desc: 'Theo dõi tình hình Hub, chỉ số KPI và cảnh báo thời gian thực.', icon: IconOverview },
  { id: 'monitoring', legacyId: 'o02', portal: 'occ', path: '/occ/monitoring', title: 'Hub & Tài nguyên', desc: 'Theo dõi chi tiết trạng thái xe, ô đỗ và cổng sạc mạng lưới.', icon: IconResources },
  { id: 'dispatch', legacyId: 'o03', portal: 'occ', path: '/occ/dispatch', title: 'Điều phối phương tiện', desc: 'Tái cân bằng và điều phối đội xe điện giữa các trạm Hub.', icon: IconDispatch },
  { id: 'incidents', legacyId: 'o04', portal: 'occ', path: '/occ/incidents', title: 'Xử lý sự cố', desc: 'Ghi nhận, điều tra, chuyển cấp và khắc phục sự cố vận hành.', icon: IconIncident },
  { id: 'charging', legacyId: 'o05', portal: 'occ', path: '/occ/charging', title: 'Quản lý lịch sạc', desc: 'Điều hành phiên sạc xe chia sẻ và hàng chờ sạc thông minh.', icon: IconCharging },
  { id: 'simulation', legacyId: 'o06', portal: 'occ', path: '/occ/simulation', title: 'Kịch bản giả định', desc: 'Khởi chạy kịch bản What-If độc lập để dự báo nhu cầu di chuyển.', icon: IconSimulation },
  { id: 'simulation-results', legacyId: 'o07', portal: 'occ', path: '/occ/simulation-results', title: 'Kết quả mô phỏng', desc: 'Xem phân tích dự báo và số liệu thống kê từ kịch bản What-If.', icon: IconOverview },
  { id: 'recommendations', legacyId: 'o08', portal: 'occ', path: '/occ/recommendations', title: 'Áp dụng khuyến nghị', desc: 'Phê duyệt và áp dụng các khuyến nghị tối ưu hóa từ mô phỏng.', icon: IconCheck },
  { id: 'hubs', legacyId: 'adm01', portal: 'admin', path: '/admin/hubs', title: 'Quản lý Hub', desc: 'Quản lý danh mục Hub, cấu hình ô đỗ và năng lực tiếp nhận.', icon: IconHub },
  { id: 'resources', legacyId: 'adm02', portal: 'admin', path: '/admin/resources', title: 'Xe & Trụ sạc', desc: 'Quản trị danh mục xe điện, loại cổng sạc và thông số pin.', icon: IconResources },
  { id: 'users', legacyId: 'adm03', portal: 'admin', path: '/admin/users', title: 'Quản lý tài khoản', desc: 'Quản lý danh sách người dùng, vai trò và phân quyền hệ thống.', icon: IconUsers }
];

function LegacyStaffRedirect() {
  const { legacyId } = useParams();
  const { isAdmin } = React.useContext(StaffContext);
  const legacyTarget = screens.find(s => s.legacyId === legacyId);
  if (legacyTarget) {
    return <Navigate to={legacyTarget.path} replace />;
  }
  return <Navigate to={isAdmin ? '/admin/hubs' : '/occ/overview'} replace />;
}

function Page({ expectedPortal }: { expectedPortal: 'occ' | 'admin' }) {
  const { id } = useParams();
  const { isAdmin } = React.useContext(StaffContext);
  const def = screens.find(s => s.portal === expectedPortal && s.id === id);

  if (!def) {
    const legacyMatch = screens.find(s => s.legacyId === id);
    if (legacyMatch) {
      return <Navigate to={legacyMatch.path} replace />;
    }
    return <Navigate to={isAdmin ? '/admin/hubs' : '/occ/overview'} replace />;
  }

  // Phân quyền tách biệt rõ ràng giữa Admin và Operator:
  // - Admin: Chỉ quản trị hệ thống (/admin/*), không hiển thị và không truy cập bất kỳ màn hình Operator nào (/occ/*).
  // - Operator: Điều hành mạng lưới (/occ/*), không truy cập vào các màn hình quản trị của Admin (/admin/*).
  if (isAdmin && def.portal === 'occ') {
    return <Navigate to="/admin/hubs" replace />;
  }
  if (!isAdmin && def.portal === 'admin') {
    return <Navigate to="/occ/overview" replace />;
  }

  const portalName = isAdmin ? 'Trung tâm Quản trị Hệ thống' : 'Trung tâm Điều hành Vận hành';

  return (
    <>
      <div className="heading">
        <div>
          <div className="crumb">{portalName} / {def.title}</div>
          <h1>{def.title}</h1>
          <p>{def.desc}</p>
        </div>
      </div>
      {def.id === 'overview' && <RealOverviewCards />}
      {['overview', 'monitoring'].includes(def.id) && <RealMonitoring key={def.id} details={def.id === 'monitoring'} />}
      {def.id === 'monitoring' && <RealAssistedReturns />}
      {def.id === 'dispatch' && <RealDispatch />}
      {def.id === 'incidents' && <RealIncidents />}
      {def.id === 'charging' && <RealCharging operator />}
      {['simulation', 'simulation-results', 'recommendations'].includes(def.id) && <RealSimulation key={def.id} screen={def.id} />}
      {def.id === 'hubs' && <RealHubs />}
      {def.id === 'resources' && <RealResources />}
      {def.id === 'users' && <RealUsers />}
    </>
  );
}

  function OperatorApp() {
    const navigate = useNavigate();
    const [currentUser, setCurrentUser] = useState<StaffInfo | null>(null);
    const [busyLogout, setBusyLogout] = useState(false);

    useEffect(() => {
      const c = new AbortController();
      api.request<StaffInfo>('/users/me', { signal: c.signal })
        .then(u => setCurrentUser(u))
        .catch(() => setCurrentUser(null));
      return () => c.abort();
    }, []);

    async function handleLogout() {
      setBusyLogout(true);
      try {
        await api.request('/auth/logout', { method: 'POST' });
        navigate('/login', { replace: true });
      } catch {
        navigate('/login', { replace: true });
      } finally {
        setBusyLogout(false);
      }
    }

    if (!currentUser) {
      return (
        <div style={{ display: 'flex', justifyContent: 'center', alignItems: 'center', height: '100vh', color: '#64748b' }}>
          Đang tải thông tin không gian điều hành...
        </div>
      );
    }

    const isAdmin = currentUser.role === 'Admin';
    const roleKey = (currentUser.role || '').toLowerCase();

    return (
      <StaffContext.Provider value={{ user: currentUser, isAdmin }}>
        <div className="layout">
          {/* Sidebar phân cấp chuẩn mực Enterprise */}
          <aside>
            <div className="brand">
              <div className="logo-badge">
                <IconHub size={22} />
              </div>
              <div>
                <strong>SEMHub</strong>
                <small>SMART E-MOBILITY HUB</small>
              </div>
            </div>

            {/* Nhóm Điều hành Vận hành (Dành riêng cho Operator: /occ/*) */}
            {!isAdmin && (
              <>
                <div className="side-label">ĐIỀU HÀNH VẬN HÀNH</div>
                <nav>
                  {screens.filter(s => s.portal === 'occ').map(s => {
                    const IconComp = s.icon;
                    return (
                      <NavLink key={s.id} to={s.path} className={({ isActive }) => (isActive ? 'active' : '')}>
                        <span className="navicon"><IconComp size={16} /></span>
                        <span>{s.title}</span>
                      </NavLink>
                    );
                  })}
                </nav>
              </>
            )}

            {/* Nhánh Quản trị Hệ thống (Dành riêng cho Admin: /admin/*, loại bỏ 100% UI Operator) */}
            {isAdmin && (
              <>
                <div className="side-label">QUẢN TRỊ HỆ THỐNG</div>
                <nav>
                  {screens.filter(s => s.portal === 'admin').map(s => {
                    const IconComp = s.icon;
                    return (
                      <NavLink key={s.id} to={s.path} className={({ isActive }) => (isActive ? 'active' : '')}>
                        <span className="navicon"><IconComp size={16} /></span>
                        <span>{s.title}</span>
                      </NavLink>
                    );
                  })}
                </nav>
              </>
            )}
          </aside>

          {/* Nội dung chính */}
          <main>
            <header>
              <div className="header-title">
                <span>{isAdmin ? 'Trung tâm Quản trị Hệ thống' : 'Trung tâm Điều hành Vận hành'}</span>
              </div>
              <div style={{ display: 'flex', gap: '14px', alignItems: 'center' }}>
                <NavLink
                  to="/student/catalog"
                  style={{
                    color: '#2563eb',
                    textDecoration: 'none',
                    fontWeight: 600,
                    fontSize: '13px',
                    display: 'inline-flex',
                    alignItems: 'center',
                    gap: '6px'
                  }}
                >
                  <IconCar size={15} />
                  <span>Cổng Người Dùng</span>
                </NavLink>
                <span style={{ color: '#cbd5e1' }}>|</span>
                <div
                  style={{
                    display: 'inline-flex',
                    alignItems: 'center',
                    gap: '8px',
                    color: '#1e293b',
                    fontSize: '13px',
                    fontWeight: 600
                  }}
                >
                  <IconUser size={15} />
                  <span>{currentUser.fullName}</span>
                  <span className={`auth-role-badge role-${roleKey}`}>
                    {currentUser.role}
                  </span>
                </div>
                <button
                  type="button"
                  onClick={handleLogout}
                  disabled={busyLogout}
                  className="header-logout-btn"
                  title="Đăng xuất"
                >
                  <IconLogOut size={14} />
                  <span>Đăng xuất</span>
                </button>
              </div>
            </header>
            <div className="content">
              <Routes>
                <Route path="occ" element={<Navigate to="/occ/overview" replace />} />
                <Route path="occ/:id" element={<Page expectedPortal="occ" />} />
                <Route path="admin" element={<Navigate to="/admin/hubs" replace />} />
                <Route path="admin/:id" element={<Page expectedPortal="admin" />} />
                <Route path=":legacyId" element={<LegacyStaffRedirect />} />
                <Route path="*" element={<Navigate to={isAdmin ? '/admin/hubs' : '/occ/overview'} replace />} />
              </Routes>
            </div>
          </main>
        </div>
      </StaffContext.Provider>
    );
  }

  function App() {
    return (
      <BrowserRouter>
        <Routes>
          {/* Route gốc: Tự động điều hướng theo trạng thái đăng nhập và vai trò */}
          <Route path="/" element={<RootRedirect />} />

          {/* Trang Đăng nhập & Đăng ký */}
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />

          {/* Trang giám sát IoT */}
          <Route path="/iot-monitor" element={<IoTMonitorPage />} />

          {/* Cổng Sinh viên & Xe Cá Nhân: Được bảo vệ bởi RequireAuth */}
          <Route
            path="/student/:page"
            element={
              <RequireAuth>
                <StudentPage />
              </RequireAuth>
            }
          />
          <Route path="/student" element={<Navigate to="/student/catalog" replace />} />

          {/* Aliases thân thiện */}
          <Route path="/app/*" element={<Navigate to="/student/catalog" replace />} />

          {/* Cổng Điều Hành OCC & Quản trị Admin: Được bảo vệ nghiêm ngặt bởi RequireStaff */}
          <Route
            path="/*"
            element={
              <RequireStaff>
                <OperatorApp />
              </RequireStaff>
            }
          />
        </Routes>
      </BrowserRouter>
    );
  }

  createRoot(document.getElementById('root')!).render(
    <React.StrictMode>
      <App />
    </React.StrictMode>
  );
