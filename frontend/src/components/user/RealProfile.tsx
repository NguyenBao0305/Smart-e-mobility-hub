import {useEffect, useState, type FormEvent} from 'react';
import {ApiClient} from '../../api/client';
import {IconMail, IconPhone, IconUser} from '../common/Icons';

const api = new ApiClient();

type Profile = {
  id: number;
  email: string;
  fullName: string;
  phoneNumber: string | null;
  studentCode: string | null;
  role: string;
  version: number;
};

export function RealProfile() {
  const [profile, setProfile] = useState<Profile | null>(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const c = new AbortController();
    api.request<Profile>('/users/me', {signal: c.signal})
      .then(setProfile)
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, []);

  async function save(e: FormEvent) {
    e.preventDefault();
    if (!profile) return;
    if (profile.phoneNumber && !/^0\d{9}$/.test(profile.phoneNumber)) {
      setError('SĐT phải gồm 10 số bắt đầu bằng 0');
      return;
    }
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const result = await api.request<Profile>('/users/me', {
        method: 'PUT',
        body: {
          fullName: profile.fullName,
          phoneNumber: profile.phoneNumber,
          expectedVersion: profile.version
        }
      });
      setProfile(result);
      setNotice('Đã lưu hồ sơ');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể lưu hồ sơ.');
    } finally {
      setBusy(false);
    }
  }

  const initials = (profile?.fullName || 'U')
    .trim()
    .split(/\s+/)
    .slice(-2)
    .map(w => w[0]?.toUpperCase() || '')
    .join('');

  return (
    <div className="m-stack">
      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}

      {profile && (
        <>
          <div className="m-profile-hero">
            <div className="m-avatar">{initials || <IconUser size={22} />}</div>
            <div className="m-profile-meta">
              <div className="m-profile-name">{profile.fullName}</div>
              <div className="m-profile-tags">
                <span className="m-pill m-pill-blue">
                  {profile.role === 'Student' ? 'Sinh viên' : profile.role === 'PrivateEVOwner' ? 'Chủ xe' : profile.role}
                </span>
                {profile.studentCode && <span className="m-pill m-pill-neutral">{profile.studentCode}</span>}
              </div>
              <div className="m-profile-email">
                <IconMail size={12} /> {profile.email}
              </div>
            </div>
          </div>

          <form onSubmit={save} className="m-card m-form">
            <label className="m-field">
              <span className="m-field-label"><IconUser size={13} /> Họ tên</span>
              <input
                required
                maxLength={100}
                value={profile.fullName}
                onChange={e => setProfile({...profile, fullName: e.target.value})}
              />
            </label>

            <label className="m-field">
              <span className="m-field-label"><IconPhone size={13} /> Số điện thoại</span>
              <input
                type="tel"
                maxLength={10}
                placeholder="0912345678"
                value={profile.phoneNumber || ''}
                onChange={e => setProfile({...profile, phoneNumber: e.target.value.replace(/\D/g, '').slice(0, 10)})}
              />
            </label>

            <button disabled={busy} className="m-btn-primary m-btn-block">
              {busy ? 'Đang lưu...' : 'Cập nhật hồ sơ'}
            </button>
          </form>
        </>
      )}
    </div>
  );
}
