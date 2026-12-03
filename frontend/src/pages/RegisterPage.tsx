import React, {useEffect, useState, type FormEvent} from 'react';
import {Link, useNavigate} from 'react-router-dom';
import {ApiClient} from '../api/client';
import {
  IconCar,
  IconCheck,
  IconEye,
  IconEyeOff,
  IconHub,
  IconLock,
  IconMail,
  IconPhone,
  IconShield,
  IconUser
} from '../components/common/Icons';

type RegisterRole = 'Student' | 'PrivateEVOwner';

interface CurrentUserInfo {
  id?: number;
  fullName: string;
  role: string;
  email?: string;
  studentCode?: string;
  phoneNumber?: string;
}

const api = new ApiClient();

export default function RegisterPage() {
  const navigate = useNavigate();
  const [role, setRole] = useState<RegisterRole>('Student');

  // Form states
  const [fullName, setFullName] = useState('');
  const [studentCode, setStudentCode] = useState('');
  const [email, setEmail] = useState('');
  const [phoneNumber, setPhoneNumber] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  const [busy, setBusy] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');
  const [successMsg, setSuccessMsg] = useState('');

  // Nếu người dùng đã đăng nhập thì tự động chuyển hướng
  useEffect(() => {
    const controller = new AbortController();
    api.request<CurrentUserInfo>('/users/me', {signal: controller.signal})
      .then(user => {
        if (user && user.role) {
          if (user.role === 'Admin') {
            navigate('/admin/hubs', {replace: true});
          } else if (user.role === 'Operator') {
            navigate('/occ/overview', {replace: true});
          } else if (user.role === 'PrivateEVOwner') {
            navigate('/student/private-ev', {replace: true});
          } else {
            navigate('/student/catalog', {replace: true});
          }
        }
      })
      .catch(() => {});
    return () => controller.abort();
  }, []);

  async function handleRegister(e: FormEvent) {
    e.preventDefault();
    setErrorMsg('');
    setSuccessMsg('');

    // Client-side validations
    if (!fullName.trim()) {
      setErrorMsg('Vui lòng nhập họ và tên.');
      return;
    }

    if (!email.trim()) {
      setErrorMsg('Vui lòng nhập địa chỉ email hợp lệ.');
      return;
    }

    if (phoneNumber.trim() && !/^0\d{9}$/.test(phoneNumber.trim())) {
      setErrorMsg('Số điện thoại phải gồm đúng 10 chữ số bắt đầu bằng số 0 (VD: 0912345678).');
      return;
    }

    if (password.length < 8) {
      setErrorMsg('Mật khẩu phải có tối thiểu 8 ký tự.');
      return;
    }

    if (password !== confirmPassword) {
      setErrorMsg('Mật khẩu xác nhận không khớp.');
      return;
    }

    setBusy(true);

    try {
      // 1. Gửi yêu cầu đăng ký
      await api.request('/auth/register', {
        method: 'POST',
        body: {
          email: email.trim(),
          password,
          confirmPassword,
          fullName: fullName.trim(),
          studentCode: studentCode.trim() || undefined,
          phoneNumber: phoneNumber.trim() || undefined,
          role
        }
      });

      setSuccessMsg('Đăng ký tài khoản thành công! Đang tự động đăng nhập...');

      // 2. Tự động đăng nhập
      const user = await api.request<CurrentUserInfo>('/auth/login', {
        method: 'POST',
        body: {
          email: email.trim(),
          password
        }
      });

      setSuccessMsg(`Chào mừng ${user.fullName}! Đang chuyển hướng vào hệ thống...`);
      setTimeout(() => {
        if (user.role === 'Admin') {
          navigate('/admin/hubs', {replace: true});
        } else if (user.role === 'Operator') {
          navigate('/occ/overview', {replace: true});
        } else if (user.role === 'PrivateEVOwner') {
          navigate('/student/private-ev', {replace: true});
        } else {
          navigate('/student/catalog', {replace: true});
        }
      }, 500);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Đăng ký không thành công. Vui lòng thử lại.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page-root">
      <div className="auth-page-container register-container">
        {/* Header bar */}
        <div className="auth-register-card">
          <div className="auth-register-top">
            <Link to="/login" className="auth-brand-link">
              <div className="auth-hero-logo small">
                <IconHub size={22} />
              </div>
              <span className="auth-brand-name">SEMHub</span>
            </Link>
            <Link to="/login" className="auth-back-link">
              ← Đã có tài khoản? <strong>Đăng nhập</strong>
            </Link>
          </div>

          <div className="auth-card-header">
            <h2>Tạo tài khoản mới</h2>
            <p>Tham gia mạng lưới di chuyển điện thông minh trường đại học SEMHub</p>
          </div>

          {/* Account Role Selector */}
          <div className="auth-role-tabs">
            <button
              type="button"
              className={`auth-role-tab ${role === 'Student' ? 'active' : ''}`}
              onClick={() => setRole('Student')}
            >
              <div className="auth-role-tab-icon">
                <IconCar size={20} />
              </div>
              <div className="auth-role-tab-text">
                <strong>Sinh viên trường</strong>
                <span>Mượn trả xe điện dùng chung · Mã số sinh viên tùy chọn</span>
              </div>
              {role === 'Student' && (
                <div className="auth-role-tab-check">
                  <IconCheck size={16} />
                </div>
              )}
            </button>

            <button
              type="button"
              className={`auth-role-tab ${role === 'PrivateEVOwner' ? 'active' : ''}`}
              onClick={() => setRole('PrivateEVOwner')}
            >
              <div className="auth-role-tab-icon">
                <IconShield size={20} />
              </div>
              <div className="auth-role-tab-text">
                <strong>Chủ xe điện cá nhân</strong>
                <span>Đỗ xe và đặt lịch sạc xe riêng · Mã số sinh viên tùy chọn</span>
              </div>
              {role === 'PrivateEVOwner' && (
                <div className="auth-role-tab-check">
                  <IconCheck size={16} />
                </div>
              )}
            </button>
          </div>

          {/* Alert status */}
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

          {/* Registration Form */}
          <form onSubmit={handleRegister} className="auth-form" autoComplete="off">
            <div className="auth-form-grid">
              {/* Họ tên */}
              <div className="auth-field">
                <label htmlFor="reg-name">Họ và tên *</label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconUser size={16} />
                  </span>
                  <input
                    id="reg-name"
                    required
                    maxLength={100}
                    placeholder="VD: Nguyễn Văn A"
                    value={fullName}
                    onChange={e => setFullName(e.target.value)}
                    autoComplete="name"
                    disabled={busy}
                  />
                </div>
              </div>

              {/* MSSV */}
              <div className="auth-field">
                <label htmlFor="reg-code">
                  Mã số sinh viên (Tùy chọn)
                </label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconHub size={16} />
                  </span>
                  <input
                    id="reg-code"
                    maxLength={20}
                    placeholder="VD: 0000001 (Nếu có)"
                    value={studentCode}
                    onChange={e => setStudentCode(e.target.value)}
                    disabled={busy}
                  />
                </div>
              </div>

              {/* Email */}
              <div className="auth-field">
                <label htmlFor="reg-email">Địa chỉ Email *</label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconMail size={16} />
                  </span>
                  <input
                    id="reg-email"
                    type="email"
                    required
                    maxLength={150}
                    placeholder="VD: yourname@school.example"
                    value={email}
                    onChange={e => setEmail(e.target.value)}
                    autoComplete="email"
                    disabled={busy}
                  />
                </div>
              </div>

              {/* Số điện thoại */}
              <div className="auth-field">
                <label htmlFor="reg-phone">Số điện thoại (10 chữ số)</label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconPhone size={16} />
                  </span>
                  <input
                    id="reg-phone"
                    type="tel"
                    maxLength={10}
                    placeholder="VD: 0912345678"
                    value={phoneNumber}
                    onChange={e => setPhoneNumber(e.target.value.replace(/\D/g, '').slice(0, 10))}
                    autoComplete="tel"
                    disabled={busy}
                  />
                </div>
                {phoneNumber && !/^0\d{9}$/.test(phoneNumber) && (
                  <span className="auth-inline-hint error">
                    Số điện thoại phải có 10 chữ số bắt đầu bằng 0
                  </span>
                )}
              </div>

              {/* Mật khẩu */}
              <div className="auth-field">
                <label htmlFor="reg-pw">Mật khẩu * (tối thiểu 8 ký tự)</label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconLock size={16} />
                  </span>
                  <input
                    id="reg-pw"
                    type={showPassword ? 'text' : 'password'}
                    required
                    minLength={8}
                    maxLength={72}
                    placeholder="Nhập tối thiểu 8 ký tự"
                    value={password}
                    onChange={e => setPassword(e.target.value)}
                    autoComplete="new-password"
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
                {password && password.length < 8 && (
                  <span className="auth-inline-hint error">
                    Còn thiếu {8 - password.length} ký tự
                  </span>
                )}
              </div>

              {/* Xác nhận mật khẩu */}
              <div className="auth-field">
                <label htmlFor="reg-confirm">Xác nhận lại mật khẩu *</label>
                <div className="auth-input-wrap">
                  <span className="auth-input-icon">
                    <IconLock size={16} />
                  </span>
                  <input
                    id="reg-confirm"
                    type={showPassword ? 'text' : 'password'}
                    required
                    maxLength={72}
                    placeholder="Nhập lại chính xác mật khẩu trên"
                    value={confirmPassword}
                    onChange={e => setConfirmPassword(e.target.value)}
                    autoComplete="new-password"
                    disabled={busy}
                  />
                </div>
                {confirmPassword && password !== confirmPassword && (
                  <span className="auth-inline-hint error">
                    Mật khẩu xác nhận chưa khớp
                  </span>
                )}
              </div>
            </div>

            <button
              type="submit"
              disabled={busy}
              className="auth-submit-btn"
              style={{marginTop: '20px'}}
            >
              {busy ? (
                <span>Đang tạo tài khoản & kết nối...</span>
              ) : (
                <span>Đăng ký & Tự động vào hệ thống</span>
              )}
            </button>
          </form>

          <div className="auth-card-footer">
            <p>
              Đã có tài khoản SEMHub?{' '}
              <Link to="/login" className="auth-link">
                Đăng nhập ngay
              </Link>
            </p>
          </div>
        </div>
      </div>
    </div>
  );
}

export { RegisterPage };
