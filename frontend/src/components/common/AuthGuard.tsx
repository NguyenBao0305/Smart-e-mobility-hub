import React, { useEffect, useState } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { ApiClient } from '../../api/client';
import { IconHub } from './Icons';

export interface AuthUser {
  id?: number;
  fullName: string;
  role: string;
  email?: string;
  studentCode?: string;
  phoneNumber?: string;
}

const api = new ApiClient();

export function AuthLoadingScreen({ message = 'Đang xác thực phiên làm việc...' }: { message?: string }) {
  return (
    <div className="auth-loading-container">
      <div className="auth-loading-card">
        <div className="auth-loading-icon-wrap">
          <div className="auth-loading-icon">
            <IconHub size={32} />
          </div>
          <div className="auth-loading-pulse" />
        </div>
        <div className="auth-loading-brand">SEMHub</div>
        <div className="auth-loading-sub">Smart E-Mobility Campus Platform</div>
        <p className="auth-loading-message">{message}</p>
      </div>
    </div>
  );
}

/**
 * RequireAuth: Bọc các trang yêu cầu người dùng phải đăng nhập (Cổng Sinh viên, Xe cá nhân, ...).
 * Nếu chưa đăng nhập -> Chuyển hướng ngay về /login.
 */
export function RequireAuth({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<AuthUser | null | undefined>(undefined);
  const location = useLocation();

  useEffect(() => {
    const controller = new AbortController();
    api.request<AuthUser>('/users/me', { signal: controller.signal })
      .then(u => setUser(u))
      .catch(e => {
        if (e.name !== 'AbortError') {
          setUser(null);
        }
      });
    return () => controller.abort();
  }, []);

  if (user === undefined) {
    return <AuthLoadingScreen message="Đang kiểm tra quyền truy cập..." />;
  }

  if (!user) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }

  return <>{children}</>;
}

/**
 * RequireStaff: Bọc các trang Cổng Điều Hành OCC và Quản trị Admin.
 * - Chưa đăng nhập -> Chuyển về /login.
 * - Là Student hoặc PrivateEVOwner -> Chuyển về Cổng Sinh Viên (/student/catalog).
 * - Chỉ Operator hoặc Admin mới được phép vào.
 */
export function RequireStaff({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<AuthUser | null | undefined>(undefined);

  useEffect(() => {
    const controller = new AbortController();
    api.request<AuthUser>('/users/me', { signal: controller.signal })
      .then(u => setUser(u))
      .catch(e => {
        if (e.name !== 'AbortError') {
          setUser(null);
        }
      });
    return () => controller.abort();
  }, []);

  if (user === undefined) {
    return <AuthLoadingScreen message="Đang xác minh quyền điều hành OCC..." />;
  }

  if (!user) {
    return <Navigate to="/login" replace />;
  }

  if (['Student', 'PrivateEVOwner'].includes(user.role)) {
    return <Navigate to={user.role === 'PrivateEVOwner' ? '/student/private-ev' : '/student/catalog'} replace />;
  }

  return <>{children}</>;
}

/**
 * RootRedirect: Điều hướng trang chủ '/'
 * - Chưa login -> /login
 * - Operator -> /occ/overview
 * - Admin -> /admin/hubs
 * - Student / PrivateEVOwner -> /student/catalog | /student/private-ev
 */
export function RootRedirect() {
  const [user, setUser] = useState<AuthUser | null | undefined>(undefined);

  useEffect(() => {
    const controller = new AbortController();
    api.request<AuthUser>('/users/me', { signal: controller.signal })
      .then(u => setUser(u))
      .catch(e => {
        if (e.name !== 'AbortError') {
          setUser(null);
        }
      });
    return () => controller.abort();
  }, []);

  if (user === undefined) {
    return <AuthLoadingScreen message="Đang khởi tạo ứng dụng..." />;
  }

  if (!user) {
    return <Navigate to="/login" replace />;
  }

    if (user.role === 'Admin') {
      return <Navigate to="/admin/hubs" replace />;
    }

    if (user.role === 'Operator') {
      return <Navigate to="/occ/overview" replace />;
    }

    if (user.role === 'PrivateEVOwner') {
      return <Navigate to="/student/private-ev" replace />;
    }

    return <Navigate to="/student/catalog" replace />;
  }
