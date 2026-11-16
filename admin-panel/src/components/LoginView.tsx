import React, { useState } from 'react';
import { Lock, ShieldCheck } from 'lucide-react';
import { apiClient, ApiError } from '../api/client';
import { getApiBaseUrl } from '../config';
import type { AuthSession } from '../types';

interface Props {
  onSuccess: (session: AuthSession) => void;
}

export const LoginView: React.FC<Props> = ({ onSuccess }) => {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      const session = await apiClient.login(email.trim(), password);
      onSuccess(session);
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('Unable to reach backend API server. Verify CORS and API URL.');
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="login-page">
      <form className="login-box" onSubmit={handleSubmit}>
        <div className="brand" style={{ padding: 0 }}>
          <div className="brand-mark">
            <ShieldCheck size={20} />
          </div>
          <div>
            <div className="brand-title">CCMS Admin Portal</div>
            <div className="brand-sub">Call Compliance & Recording Management</div>
          </div>
        </div>

        <div className="api-pill">API: {getApiBaseUrl()}</div>

        {error && <div className="alert alert-error">{error}</div>}

        <div className="field">
          <label htmlFor="login-email">Work Email</label>
          <input
            id="login-email"
            className="input"
            type="email"
            required
            placeholder="admin@company.com"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
          />
        </div>

        <div className="field">
          <label htmlFor="login-password">Password</label>
          <input
            id="login-password"
            className="input"
            type="password"
            required
            placeholder="••••••••••••"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
        </div>

        <button className="btn btn-primary" type="submit" disabled={loading}>
          <Lock size={15} />
          {loading ? 'Signing in...' : 'Sign In'}
        </button>

        <div className="muted" style={{ textAlign: 'center' }}>
          Authorized SUPER_ADMIN, ADMIN, and MANAGER accounts only.
        </div>
      </form>
    </div>
  );
};
