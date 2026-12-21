import { Request, Response, NextFunction } from 'express';
import { getAuthAdmin, getOrCreateUserAccount, isEmailAllowed } from './firestore.js';
import { UserAccount } from './types.js';

export interface AuthenticatedRequest extends Request {
  user?: UserAccount;
}

/**
 * Verifies Firebase ID Token on every /api/* request and enforces the 50-member allowlist.
 */
export async function requireAuth(
  req: AuthenticatedRequest,
  res: Response,
  next: NextFunction
): Promise<void> {
  const header = req.headers.authorization || '';
  if (!header.startsWith('Bearer ')) {
    res.status(401).json({ errorAr: 'يرجى تسجيل الدخول بحساب جوجل أولاً.' });
    return;
  }

  const idToken = header.slice('Bearer '.length).trim();
  if (!idToken) {
    res.status(401).json({ errorAr: 'يرجى تسجيل الدخول بحساب جوجل أولاً.' });
    return;
  }

  try {
    const decoded = await getAuthAdmin().verifyIdToken(idToken);
    const email = (decoded.email || '').trim().toLowerCase();
    if (!email) {
      res.status(403).json({ errorAr: 'تعذّر التحقق من البريد الإلكتروني لحسابك.' });
      return;
    }

    const allowed = await isEmailAllowed(email);
    if (!allowed) {
      res.status(403).json({ errorAr: 'هذا التطبيق مخصص لقائمة الأصدقاء المدعوين فقط.' });
      return;
    }

    req.user = await getOrCreateUserAccount(decoded.uid, email, decoded.name || '');
    next();
  } catch {
    res.status(401).json({ errorAr: 'انتهت جلسة الدخول، يرجى إعادة المحاولة.' });
  }
}

export function requireAdmin(
  req: AuthenticatedRequest,
  res: Response,
  next: NextFunction
): void {
  if (!req.user?.isAdmin) {
    res.status(403).json({ errorAr: 'هذه الصلاحية مخصصة لمشرف التطبيق فقط.' });
    return;
  }
  next();
}
