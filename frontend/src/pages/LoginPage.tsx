import React, { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiClient } from '../api/client';
import {
  IconCar,
  IconCharging,
  IconCheck,
  IconDispatch,
  IconEye,
  IconEyeOff,
  IconHub,
  IconLock,
  IconMail,
  IconShield
} from '../components/common/Icons';

interface CurrentUserInfo {
  id?: number;
  fullName: string;
  role: string;
  email?: string;
  studentCode?: string;
  phoneNumber?: string;
}

const api = new ApiClient();

export default function LoginPage() {
  const navigate = useNavigate();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [busy, setBusy] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [successMsg, setSuccessMsg] = useState('');

  // Kiểm tra nếu đã đăng nhập trước đó thì điều hướng luôn vào cổng phù hợp
  useEffect(() => {
    const controller = new AbortController();
    api.request<CurrentUserInfo>('/users/me', { signal: controller.signal })
      .then(user => {
        if (user && user.role) {
          redirectByRole(user.role);
        }
      })
      .catch(() => { });
    return () => controller.abort();
  }, []);

  function redirectByRole(role: string) {
      if (role === 'Admin') {
        navigate('/admin/hubs', { replace: true });
      } else if (role === 'Operator') {
        navigate('/occ/overview', { replace: true });
      } else if (role === 'PrivateEVOwner') {
        navigate('/student/private-ev', { replace: true });
      } else {
        navigate('/student/catalog', { replace: true });
      }
    }

    async function handleFormSubmit(e: FormEvent) {
      e.preventDefault();
      if (!email.trim() || !password) return;

      setBusy(true);
      setErrorMsg('');
      setSuccessMsg('');

      try {
        const user = await api.request<CurrentUserInfo>('/auth/login', {
          method: 'POST',
          body: { email: email.trim(), password }
        });

        setSuccessMsg(`Đăng nhập thành công! Chào mừng ${user.fullName}`);
        setTimeout(() => {
          redirectByRole(user.role);
        }, 350);
      } catch (err) {
        setErrorMsg(err instanceof Error ? err.message : 'Tài khoản hoặc mật khẩu không chính xác.');
      } finally {
        setBusy(false);
      }
    }

    return (
      <div className="auth-page-root">
        <div className="auth-page-container">
          {/* Left Side: Platform Hero & Branding */}
          <div className="auth-hero-panel">
            <div className="auth-hero-overlay" />
            <div className="auth-hero-content">
              <div className="auth-hero-brand">
                <div className="auth-hero-logo">
                  <IconHub size={28} />
                </div>
                <div className="auth-hero-title-group">
                  <span className="auth-hero-brand-name">SEMHub</span>
                  <span className="auth-hero-brand-sub">Smart E-Mobility Campus</span>
                </div>
              </div>

              <div className="auth-hero-headline">
                <h1>Nền tảng Di chuyển Xanh & Điều hành Hạ tầng Thông minh</h1>
                <p>
                  Giải pháp toàn diện kết nối xe điện dùng chung, trạm sạc thông minh và trung tâm điều phối vận hành cho khuôn viên trường đại học.
                </p>
              </div>

              <div className="auth-feature-list">
                <div className="auth-feature-item">
                  <div className="auth-feature-icon">
                    <IconCar size={18} />
                  </div>
                  <div>
                    <strong>Mạng lưới xe chia sẻ tức thời</strong>
                    <span>Tra cứu khả dụng, mở khóa xe và di chuyển liền mạch giữa các Hub trường học.</span>
                  </div>
                </div>

                <div className="auth-feature-item">
                  <div className="auth-feature-icon">
                    <IconCharging size={18} />
                  </div>
                  <div>
                    <strong>Hạ tầng sạc & Đỗ xe tự động</strong>
                    <span>Hỗ trợ cả xe công cộng và xe điện cá nhân với thuật toán xếp lịch sạc tối ưu.</span>
                  </div>
                </div>

                <div className="auth-feature-item">
                  <div className="auth-feature-icon">
                    <IconDispatch size={18} />
                  </div>
                  <div>
                    <strong>Trung tâm Điều hành Vận hành chuẩn Enterprise</strong>
                    <span>Giám sát cân bằng tải thời gian thực, điều phối xe tự động và mô phỏng What-If.</span>
                  </div>
                </div>
              </div>

              <div className="auth-hero-footer">
                <div className="auth-hero-badge">
                  <IconCheck size={14} /> Tiêu chuẩn Khuôn viên Không phát thải
                </div>
                <div className="auth-hero-badge">
                  <IconShield size={14} /> Bảo mật & Phân quyền đa cấp
                </div>
              </div>
            </div>
          </div>

          {/* Right Side: Login Card */}
          <div className="auth-form-panel">
            <div className="auth-form-card">
              <div className="auth-card-header">
                <div className="auth-card-badge">Đăng nhập tài khoản</div>
                <h2>Chào mừng bạn trở lại</h2>
                <p>Nhập email và mật khẩu của bạn để truy cập hệ thống</p>
              </div>

              {/* Status alerts */}
              {errorMsg && (
                <div className="auth-alert error" role="alert">
                  <span>{errorMsg}</span>
                </div>
              )}
              {successMsg && (
                <div className="auth-alert success" role="status">
                  <span>{successMsg}</span>
                </div>
              )}

              {/* Login Form */}
              <form onSubmit={handleFormSubmit} className="auth-form">
                <div className="auth-field">
                  <label htmlFor="login-email">Địa chỉ Email</label>
                  <div className="auth-input-wrap">
                    <span className="auth-input-icon">
                      <IconMail size={16} />
                    </span>
                    <input
                      id="login-email"
                      type="email"
                      required
                      maxLength={150}
                      placeholder="VD: name@school.example"
                      value={email}
                      onChange={e => setEmail(e.target.value)}
                      autoComplete="email"
                      disabled={busy}
                    />
                  </div>
                </div>

                <div className="auth-field">
                  <div className="auth-label-row">
                    <label htmlFor="login-password">Mật khẩu</label>
                  </div>
                  <div className="auth-input-wrap">
                    <span className="auth-input-icon">
                      <IconLock size={16} />
                    </span>
                    <input
                      id="login-password"
                      type={showPassword ? 'text' : 'password'}
                      required
                      maxLength={72}
                      placeholder="Nhập mật khẩu của bạn"
                      value={password}
                      onChange={e => setPassword(e.target.value)}
                      autoComplete="current-password"
                      disabled={busy}
                    />
                    <button
                      type="button"
                      className="auth-pw-toggle"
                      onClick={() => setShowPassword(!showPassword)}
                      tabIndex={-1}
                      aria-label={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                    >
                      {showPassword ? <IconEyeOff size={16} /> : <IconEye size={16} />}
                    </button>
                  </div>
                </div>

                <button
                  type="submit"
                  disabled={busy}
                  className="auth-submit-btn"
                >
                  {busy ? (
                    <span>Đang xử lý đăng nhập...</span>
                  ) : (
                    <span>Đăng nhập vào hệ thống</span>
                  )}
                </button>
              </form>

              <div className="auth-card-footer">
                <p>
                  Chưa có tài khoản?{' '}
                  <Link to="/register" className="auth-link">
                    Đăng ký ngay
                  </Link>
                </p>
              </div>
            </div>
          </div>
        </div>
      </div>
    );
  }

  export { LoginPage };
