import React, { useEffect, useState } from 'react';
import { Link, Navigate, NavLink, useLocation, useNavigate, useParams } from 'react-router-dom';
import '../styles/student.css';
import {
  RealCatalog,
  RealTrips,
  RealParking,
  RealReservations,
  RealPrivateBooking,
  RealProfile,
  RealAvailability
} from '../components/user';
import { RealCharging } from '../components/occ';
import { ApiClient } from '../api/client';
import {
  IconCar,
  IconCharging,
  IconClock,
  IconDispatch,
  IconHub,
  IconLogOut,
  IconParking,
  IconShield,
  IconUser
} from '../components/common/Icons';

const api = new ApiClient();

interface UserHeaderInfo {
  fullName: string;
  role: string;
  email?: string;
  studentCode?: string;
}

const LEGACY_STUDENT_PAGE_MAP: Record<string, string> = {
  s01: 'profile',
  s02: 'catalog',
  s03: 'hubs',
  s04: 'parking',
  s05: 'trips',
  s06: 'charging',
  s07: 'history',
  s08: 'private-ev'
};

const pageTitles: Record<string, string> = {
  profile: 'Tài khoản',
  catalog: 'Thuê xe',
  hubs: 'Trạm Hub',
  parking: 'Giữ chỗ đỗ',
  trips: 'Chuyến đi',
  charging: 'Sạc xe',
  history: 'Lịch sử',
  'private-ev': 'Xe riêng'
};

export default function StudentPortal() {
  const { page = 'catalog' } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const [currentUser, setCurrentUser] = useState<UserHeaderInfo | null>(null);
  const [busyLogout, setBusyLogout] = useState(false);

  const legacyTarget = LEGACY_STUDENT_PAGE_MAP[page];
  const pageTitle = pageTitles[page] || 'SEMHub';

  useEffect(() => {
    if (legacyTarget) return;
    const controller = new AbortController();
    api.request<UserHeaderInfo>('/users/me', { signal: controller.signal })
      .then(user => setCurrentUser(user))
      .catch(() => setCurrentUser(null));
    return () => controller.abort();
  }, [page, legacyTarget]);

  // Phân quyền điều hướng: Sinh viên không có xe riêng không vào private-ev
  useEffect(() => {
    if (!currentUser) return;
    if (currentUser.role === 'Student' && page === 'private-ev') {
      navigate('/student/catalog', { replace: true });
    }
  }, [currentUser, page, navigate]);

  const isStaff = Boolean(currentUser && ['Operator', 'Admin'].includes(currentUser.role));
  const isPrivateOwnerOrStaff = currentUser?.role === 'PrivateEVOwner' || isStaff;

  const desktopNavItems = React.useMemo(() => {
    const items = [
      { id: 'catalog', label: 'Thuê xe', icon: IconCar, match: ['catalog'] },
      { id: 'hubs', label: 'Trạm Hub', icon: IconHub, match: ['hubs'] },
      { id: 'trips', label: 'Chuyến đi', icon: IconDispatch, match: ['trips', 'charging'] },
      { id: 'parking', label: 'Giữ chỗ', icon: IconParking, match: ['parking'] }
    ];

    if (isPrivateOwnerOrStaff) {
      items.push({ id: 'private-ev', label: 'Xe riêng', icon: IconShield, match: ['private-ev'] });
    }

    items.push({ id: 'history', label: 'Lịch sử', icon: IconClock, match: ['history'] });
    return items;
  }, [isPrivateOwnerOrStaff]);

  const bottomTabs = React.useMemo(() => {
    const tab4 = isPrivateOwnerOrStaff
      ? { id: 'private-ev', label: 'Xe riêng', icon: IconShield, match: ['private-ev'] }
      : { id: 'parking', label: 'Giữ chỗ', icon: IconParking, match: ['parking'] };

    return [
      { id: 'catalog', label: 'Thuê xe', icon: IconCar, match: ['catalog'] },
      { id: 'hubs', label: 'Trạm Hub', icon: IconHub, match: ['hubs', ...(isPrivateOwnerOrStaff ? ['parking'] : [])] },
      { id: 'trips', label: 'Chuyến đi', icon: IconDispatch, match: ['trips', 'charging'] },
      tab4,
      { id: 'profile', label: 'Tài khoản', icon: IconUser, match: ['profile', 'history'] }
    ];
  }, [isPrivateOwnerOrStaff]);

  if (legacyTarget) {
    return <Navigate to={`/student/${legacyTarget}${location.search}`} replace />;
  }

  if (!pageTitles[page]) {
    return <Navigate to={`/student/catalog${location.search}`} replace />;
  }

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

  const roleShortLabel =
    currentUser?.role === 'Student'
      ? 'Sinh viên'
      : currentUser?.role === 'PrivateEVOwner'
        ? 'Chủ xe'
        : currentUser?.role || '';

  return (
    <div className="portal-shell">
      {/* Responsive Top Navigation Bar (Desktop Navbar + Compact Mobile Header) */}
      <header className="portal-header">
        <div className="portal-header-inner">
          {/* Left: Brand & Mobile Screen Title */}
          <div className="portal-header-left">
            <Link to="/student/catalog" className="portal-brand" title="SEMHub">
              <span className="app-logo-mark">
                <IconHub size={18} />
              </span>
              <span className="portal-brand-text">SEMHub</span>
            </Link>

            <div className="mobile-title-stack">
              <span className="app-screen-title">{pageTitle}</span>
              {currentUser && (
                <span className="app-user-sub">
                  {currentUser.fullName} · {roleShortLabel}
                </span>
              )}
            </div>
          </div>

          {/* Center: Desktop Horizontal Nav Tabs */}
          <nav
            className="desktop-nav"
            style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', flexWrap: 'nowrap' }}
            aria-label="Điều hướng chính"
          >
            {desktopNavItems.map(item => {
              const IconComp = item.icon;
              const isActive = item.match.includes(page);
              return (
                <NavLink
                  key={item.id}
                  to={`/student/${item.id}`}
                  className={`desktop-nav-link ${isActive ? 'active' : ''}`}
                >
                  <IconComp size={16} />
                  <span>{item.label}</span>
                </NavLink>
              );
            })}
          </nav>

          {/* Right: User Info, OCC Switch & Logout */}
          <div className="portal-header-actions">
            {currentUser && (
              <Link
                to="/student/profile"
                className={`desktop-user-pill ${page === 'profile' ? 'active' : ''}`}
                title="Tài khoản cá nhân"
              >
                <span className="desktop-user-avatar">
                  <IconUser size={14} />
                </span>
                <span className="desktop-user-name">{currentUser.fullName}</span>
                {roleShortLabel && (
                  <span className="desktop-role-badge">{roleShortLabel}</span>
                )}
              </Link>
            )}

            {isStaff && (
              <Link
                to={currentUser?.role === 'Admin' ? '/admin/hubs' : '/occ/overview'}
                className="app-occ-pill"
                title="Chuyển sang cổng điều hành OCC"
              >
                <IconShield size={13} />
                <span>OCC</span>
              </Link>
            )}

            <button
              type="button"
              onClick={handleLogout}
              disabled={busyLogout}
              className="portal-logout-btn"
              title="Đăng xuất"
              aria-label="Đăng xuất"
            >
              <IconLogOut size={15} />
              <span className="portal-logout-text">Đăng xuất</span>
            </button>
          </div>
        </div>
      </header>

      {/* Main Responsive Content Area */}
      <main className="portal-main">
        <div className="app-content-inner">
          {page === 'profile' && (
            <div className="app-account-stack">
              <RealProfile />
              <div className="app-quick-menu">
                <Link to="/student/history" className="app-menu-tile">
                  <span className="app-menu-icon blue"><IconClock size={18} /></span>
                  <span className="app-menu-label">Lịch sử</span>
                </Link>
                <Link to="/student/charging" className="app-menu-tile">
                  <span className="app-menu-icon emerald"><IconCharging size={18} /></span>
                  <span className="app-menu-label">Sạc xe</span>
                </Link>
                <Link to="/student/parking" className="app-menu-tile">
                  <span className="app-menu-icon amber"><IconParking size={18} /></span>
                  <span className="app-menu-label">Giữ chỗ</span>
                </Link>
                {isPrivateOwnerOrStaff && (
                  <Link to="/student/private-ev" className="app-menu-tile">
                    <span className="app-menu-icon indigo"><IconShield size={18} /></span>
                    <span className="app-menu-label">Xe riêng</span>
                  </Link>
                )}
              </div>
            </div>
          )}
          {page === 'catalog' && <RealCatalog currentUser={currentUser} />}
          {page === 'hubs' && <RealAvailability />}
          {page === 'parking' && <RealParking />}
          {page === 'trips' && <RealTrips />}
          {page === 'charging' && <RealCharging />}
          {page === 'history' && (
            <div className="app-history-stack">
              <RealReservations />
              <RealTrips historyOnly />
            </div>
          )}
          {page === 'private-ev' && <RealPrivateBooking />}
        </div>
      </main>

      {/* Mobile Fixed Bottom Navigation Bar (< 768px) */}
      <nav className="app-bottom-nav" aria-label="Điều hướng ứng dụng">
        {bottomTabs.map(tab => {
          const IconComp = tab.icon;
          const isTabActive = tab.match.includes(page);
          return (
            <NavLink
              key={tab.id}
              to={'/student/' + tab.id}
              className={`app-nav-item ${isTabActive ? 'active' : ''}`}
            >
              <span className="app-nav-icon">
                <IconComp size={20} />
              </span>
              <span className="app-nav-label">{tab.label}</span>
            </NavLink>
          );
        })}
      </nav>
    </div>
  );
}

export { StudentPortal };
