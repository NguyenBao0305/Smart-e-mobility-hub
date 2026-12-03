import {useEffect, useState, type FormEvent} from 'react';
import {useNavigate} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {IconCar, IconDispatch, IconHub, IconKey, IconParking, IconSettings, IconShield, IconUser} from './Icons';

const api = new ApiClient();
type Mode = 'login' | 'register';
type PortalType = 'campus' | 'staff';
type RegisterRole = 'Student' | 'PrivateEVOwner';

interface CurrentUserInfo {
  id?: number;
  fullName: string;
  role: string;
  email?: string;
  studentCode?: string;
  phoneNumber?: string;
}

export function AuthPanel({mode, onLogin, onAuthChange}: {mode: Mode; onLogin: () => void; onAuthChange?: () => void}) {
  const navigate = useNavigate();
  const [current, setCurrent] = useState<CurrentUserInfo | null>(null);
  const [portal, setPortal] = useState<PortalType>('campus');
  const [registerRole, setRegisterRole] = useState<RegisterRole>('Student');

  // Form fields
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [name, setName] = useState('');
  const [code, setCode] = useState('');
  const [phone, setPhone] = useState('');

  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);

  function resetForm() {
    setEmail('');
    setPassword('');
    setConfirm('');
    setName('');
    setCode('');
    setPhone('');
    setMessage('');
  }

  // Clear form when switching between Login and Register tabs
  useEffect(() => {
    resetForm();
  }, [mode]);

  useEffect(() => {
    const abort = new AbortController();
    api.request<CurrentUserInfo>('/users/me', {signal: abort.signal})
      .then(setCurrent)
      .catch(() => {});
    return () => abort.abort();
  }, []);

  async function handleLogout() {
    setBusy(true);
    setMessage('');
    try {
      await api.request('/auth/logout', {method: 'POST'});
      setCurrent(null);
      resetForm();
      onAuthChange?.();
      window.location.href = '/student/profile';
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Không thể đăng xuất.');
    } finally {
      setBusy(false);
    }
  }

  function handleAutoRedirect(role: string) {
    if (role === 'Operator') {
      window.location.href = '/occ/overview';
    } else if (role === 'Admin') {
      window.location.href = '/admin/hubs';
    } else if (role === 'PrivateEVOwner') {
      window.location.href = '/student/private-ev';
    } else {
      window.location.href = '/student/catalog';
    }
  }

  async function handleQuickLogin(targetEmail: string, targetPass: string = 'Demo@123') {
    setBusy(true);
    setMessage('Đang xác thực hồ sơ demo...');
    try {
      const user = await api.request<CurrentUserInfo>('/auth/login', {
        method: 'POST',
        body: {email: targetEmail, password: targetPass}
      });
      setCurrent(user);
      resetForm();
      onAuthChange?.();
      setMessage(`Đăng nhập thành công: ${user.fullName} (${user.role})`);
      setTimeout(() => handleAutoRedirect(user.role), 300);
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Đăng nhập demo thất bại.');
    } finally {
      setBusy(false);
    }
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setMessage('');

    try {
      if (mode === 'register') {
        if (password.length < 8) {
          throw new Error('Mật khẩu phải có tối thiểu 8 ký tự.');
        }
        if (password !== confirm) {
          throw new Error('Mật khẩu xác nhận không khớp.');
        }
        if (phone.trim() && !/^0\d{9}$/.test(phone.trim())) {
          throw new Error('Số điện thoại phải gồm đúng 10 chữ số bắt đầu bằng số 0 (VD: 0912345678).');
        }

        await api.request('/auth/register', {
          method: 'POST',
          body: {
            email: email.trim(),
            password,
            confirmPassword: confirm,
            fullName: name.trim(),
            studentCode: code.trim(),
            phoneNumber: phone.trim(),
            role: registerRole
          }
        });

        setMessage('Đăng ký tài khoản thành công! Đang tự động đăng nhập...');
        const user = await api.request<CurrentUserInfo>('/auth/login', {
          method: 'POST',
          body: {email: email.trim(), password}
        });
        setCurrent(user);
        resetForm();
        onAuthChange?.();
        setTimeout(() => handleAutoRedirect(user.role), 500);
      } else {
        const user = await api.request<CurrentUserInfo>('/auth/login', {
          method: 'POST',
          body: {email: email.trim(), password}
        });
        setCurrent(user);
        resetForm();
        onAuthChange?.();
        setMessage(`Đăng nhập thành công: ${user.fullName} (${user.role})`);
        setTimeout(() => handleAutoRedirect(user.role), 300);
      }
    } catch (error) {
      setMessage(error instanceof Error ? error.message : 'Không thể kết nối máy chủ.');
    } finally {
      setBusy(false);
    }
  }

  // 1. Logged in View
  if (current) {
    const roleKey = (current.role || '').toLowerCase();
    const isStaff = ['operator', 'admin'].includes(roleKey);
    return (
      <section className="card student-card auth-profile-card">
        <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: '14px'}}>
          <div style={{display: 'flex', alignItems: 'center', gap: '14px'}}>
            <div className="sidefoot-avatar" style={{width: '46px', height: '46px', fontSize: '16px'}}>
              <IconUser size={24} />
            </div>
            <div>
              <h2 style={{margin: 0, display: 'flex', alignItems: 'center', gap: '8px'}}>
                {current.fullName}
                <span className={`auth-role-badge role-${roleKey}`}>{current.role}</span>
              </h2>
              <p style={{margin: '4px 0 0', color: '#64748b', fontSize: '13px'}}>
                {current.email || 'Tài khoản hoạt động'} {current.studentCode ? `· Mã số sinh viên: ${current.studentCode}` : ''}
              </p>
            </div>
          </div>
          <button className="btn-danger" onClick={handleLogout} disabled={busy}>
            {busy ? 'Đang thoát...' : 'Đăng xuất'}
          </button>
        </div>

        <div className="auth-cta-group">
          {isStaff ? (
            <>
              <button onClick={() => navigate('/occ/overview')} className="btn-success">
                <IconDispatch size={16} /> Đến Trung Tâm Điều Hành Vận Hành
              </button>
              {current.role === 'Admin' && (
                <button onClick={() => navigate('/admin/hubs')} className="btn-danger">
                  <IconSettings size={16} /> Đến Quản Trị Hệ Thống
                </button>
              )}
              <button onClick={() => navigate('/student/catalog')} className="secondary">
                <IconHub size={16} /> Xem Cổng Sinh Viên
              </button>
            </>
          ) : (
            <>
              <button onClick={() => navigate('/student/catalog')}>
                <IconCar size={16} /> Tìm & Thuê Xe Điện
              </button>
              <button onClick={() => navigate('/student/parking')} style={{background: '#0284c7'}}>
                <IconParking size={16} /> Giữ Chỗ Đỗ Xe
              </button>
              {current.role === 'PrivateEVOwner' && (
                <button onClick={() => navigate('/student/private-ev')} style={{background: '#d97706'}}>
                  <IconShield size={16} /> Quản Lý Xe Cá Nhân
                </button>
              )}
            </>
          )}
        </div>

        {message && <p role="status" style={{color: '#15803d', fontWeight: 600, margin: '8px 0 0'}}>{message}</p>}
      </section>
    );
  }

  // 2. Register Form View
  if (mode === 'register') {
    return (
      <section className="card student-card">
        <h2>Đăng Ký Tài Khoản Người Dùng Mới</h2>
        <p>Tạo tài khoản để tham gia mạng lưới di chuyển điện thông minh trong khuôn viên trường.</p>

        <div className="auth-role-select">
          <div
            className={`auth-role-option ${registerRole === 'Student' ? 'active' : ''}`}
            onClick={() => {
              setRegisterRole('Student');
            }}
          >
            <strong>Sinh Viên Trường</strong>
            <span>Thuê xe điện chung · Bắt buộc mã số sinh viên</span>
          </div>
          <div
            className={`auth-role-option ${registerRole === 'PrivateEVOwner' ? 'active' : ''}`}
            onClick={() => {
              setRegisterRole('PrivateEVOwner');
            }}
          >
            <strong>Chủ Xe Điện Cá Nhân</strong>
            <span>Đỗ xe & đặt lịch sạc xe riêng · Mã số sinh viên tùy chọn</span>
          </div>
        </div>

        <form onSubmit={submit} autoComplete="off">
          <label className="student-field">
            Họ và tên *
            <input
              required
              maxLength={100}
              placeholder="Nguyễn Văn A"
              autoComplete="name"
              value={name}
              onChange={e => setName(e.target.value)}
            />
          </label>

          <label className="student-field">
            Mã số sinh viên (Tùy chọn)
            <input
              maxLength={20}
              placeholder="VD: 0000001 (Nếu có)"
              autoComplete="off"
              value={code}
              onChange={e => setCode(e.target.value)}
            />
          </label>

          <label className="student-field">
            Địa chỉ Email *
            <input
              type="email"
              maxLength={150}
              required
              autoComplete="new-email"
              placeholder={registerRole === 'Student' ? 'student.demo@school.example' : 'pev.demo@school.example'}
              value={email}
              onChange={e => setEmail(e.target.value)}
            />
          </label>

          <label className="student-field">
            Số điện thoại di động (10 chữ số, bắt đầu bằng 0)
            <input
              type="tel"
              maxLength={10}
              autoComplete="tel"
              placeholder="0912345678"
              value={phone}
              onChange={e => setPhone(e.target.value.replace(/\D/g, '').slice(0, 10))}
            />
            {phone && !/^0\d{9}$/.test(phone) && (
              <div className="auth-field-error">Số điện thoại phải gồm đúng 10 chữ số bắt đầu bằng số 0 (VD: 0912345678)</div>
            )}
          </label>

          <label className="student-field">
            Mật khẩu * (tối thiểu 8 ký tự)
            <input
              type="password"
              required
              minLength={8}
              maxLength={72}
              autoComplete="new-password"
              placeholder="Tối thiểu 8 ký tự"
              value={password}
              onChange={e => setPassword(e.target.value)}
            />
            {password && password.length < 8 && (
              <div className="auth-field-error">Mật khẩu còn thiếu {8 - password.length} ký tự</div>
            )}
          </label>

          <label className="student-field">
            Xác nhận mật khẩu *
            <input
              type="password"
              required
              maxLength={72}
              autoComplete="new-password"
              placeholder="Nhập lại đúng mật khẩu trên"
              value={confirm}
              onChange={e => setConfirm(e.target.value)}
            />
            {confirm && password !== confirm && (
              <div className="auth-field-error">Mật khẩu xác nhận chưa khớp</div>
            )}
          </label>

          <button disabled={busy} style={{marginTop: '20px'}}>
            {busy ? 'Đang tạo tài khoản...' : 'Hoàn tất đăng ký & Tự động đăng nhập'}
          </button>

          {message && (
            <p role="status" style={{color: message.includes('thành công') ? '#15803d' : '#ef4444', fontWeight: 600, marginTop: '14px'}}>
              {message}
            </p>
          )}
        </form>
      </section>
    );
  }

  // 3. Login Form View with 2 Portals + 1-Click Demo Profiles
  return (
    <section className="card student-card">
      <h2>Cổng Xác Thực & Đăng Nhập Hệ Thống</h2>
      <p>Chọn cổng đăng nhập tương ứng với vai trò và mục đích làm việc của bạn:</p>

      {/* Two Major Portals */}
      <div className="auth-portal-tabs">
        <div
          className={`auth-portal-tab ${portal === 'campus' ? 'active' : ''}`}
          onClick={() => {
            setPortal('campus');
            resetForm();
          }}
        >
          <strong>
            <IconCar size={18} /> Cổng Sinh Viên & Xe Cá Nhân
          </strong>
          <span>Thuê xe điện chung, giữ chỗ đỗ tức thời, đặt lịch sạc thông minh</span>
        </div>
        <div
          className={`auth-portal-tab ${portal === 'staff' ? 'active' : ''}`}
          onClick={() => {
            setPortal('staff');
            resetForm();
          }}
        >
          <strong>
            <IconDispatch size={18} /> Cổng Điều Hành & Quản Trị
          </strong>
          <span>Trung tâm OCC, điều phối mạng lưới, xử lý sự cố, What-If, Admin</span>
        </div>
      </div>

      {/* 1-Click Demo Quick Access */}
      <div className="auth-demo-section">
        <div className="auth-demo-title">
          <IconKey size={14} /> Hồ sơ thử nghiệm một chạm (Demo Profiles):
        </div>
        <div className="auth-demo-grid">
          {portal === 'campus' ? (
            <>
              <div
                className="auth-demo-card"
                onClick={() => !busy && handleQuickLogin('student.demo@school.example')}
              >
                <div className="auth-demo-card-left">
                  <div className="auth-demo-name">Sinh viên demo</div>
                  <div className="auth-demo-email">student.demo@school.example</div>
                </div>
                <span className="auth-role-badge role-student">Sinh viên</span>
              </div>

              <div
                className="auth-demo-card"
                onClick={() => !busy && handleQuickLogin('pev.demo@school.example')}
              >
                <div className="auth-demo-card-left">
                  <div className="auth-demo-name">Chủ xe demo</div>
                  <div className="auth-demo-email">pev.demo@school.example</div>
                </div>
                <span className="auth-role-badge role-privateevowner">Chủ xe riêng</span>
              </div>
            </>
          ) : (
            <>
              <div
                className="auth-demo-card"
                onClick={() => !busy && handleQuickLogin('operator.demo@school.example')}
              >
                <div className="auth-demo-card-left">
                  <div className="auth-demo-name">Điều hành viên demo</div>
                  <div className="auth-demo-email">operator.demo@school.example</div>
                </div>
                <span className="auth-role-badge role-operator">Điều hành</span>
              </div>

              <div
                className="auth-demo-card"
                onClick={() => !busy && handleQuickLogin('admin.demo@school.example')}
              >
                <div className="auth-demo-card-left">
                  <div className="auth-demo-name">Quản trị hệ thống: Admin Hệ Thống</div>
                  <div className="auth-demo-email">admin.demo@school.example</div>
                </div>
                <span className="auth-role-badge role-admin">Quản trị</span>
              </div>
            </>
          )}
        </div>
      </div>

      {/* Manual Login Form */}
      <form onSubmit={submit} autoComplete="off">
        <label className="student-field">
          Địa chỉ Email
          <input
            type="email"
            maxLength={150}
            required
            autoComplete="email"
            placeholder={portal === 'campus' ? 'student.demo@school.example' : 'operator.demo@school.example'}
            value={email}
            onChange={e => setEmail(e.target.value)}
          />
        </label>

        <label className="student-field">
          Mật khẩu
          <input
            type="password"
            required
            maxLength={72}
            autoComplete="current-password"
            placeholder="••••••••"
            value={password}
            onChange={e => setPassword(e.target.value)}
          />
        </label>

        <button disabled={busy} style={{marginTop: '16px'}}>
          {busy ? 'Đang xác thực...' : `Đăng nhập vào ${portal === 'campus' ? 'Cổng Sinh viên' : 'Cổng Điều hành OCC'}`}
        </button>

        {message && (
          <p role="status" style={{color: message.includes('thành công') ? '#15803d' : '#ef4444', fontWeight: 600, marginTop: '14px'}}>
            {message}
          </p>
        )}
      </form>
    </section>
  );
}
