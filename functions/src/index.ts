import { initializeApp } from "firebase-admin/app";
import { getAuth, UserRecord } from "firebase-admin/auth";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";

initializeApp();

const auth = getAuth();
const firestore = getFirestore();
const allowedRoles = ["driver", "management", "admin"] as const;
type AppRole = typeof allowedRoles[number];

function requireAdmin(request: { auth?: { uid: string; token: Record<string, unknown> } | null }): string {
  if (!request.auth) throw new HttpsError("unauthenticated", "Nejprve se přihlaste.");
  if (request.auth.token.role !== "admin") {
    throw new HttpsError("permission-denied", "Tuto operaci může provést pouze admin.");
  }
  return request.auth.uid;
}

function parseRole(value: unknown): AppRole {
  if (typeof value !== "string" || !allowedRoles.includes(value as AppRole)) {
    throw new HttpsError("invalid-argument", "Neplatná role uživatele.");
  }
  return value as AppRole;
}

async function getAdminUsers(): Promise<UserRecord[]> {
  const admins: UserRecord[] = [];
  let pageToken: string | undefined;
  do {
    const page = await auth.listUsers(1000, pageToken);
    admins.push(...page.users.filter(user => user.customClaims?.role === "admin"));
    pageToken = page.pageToken;
  } while (pageToken);
  return admins;
}

async function preventRemovingLastAdmin(targetUid: string, nextRole: AppRole, disabling: boolean): Promise<void> {
  if (nextRole === "admin" && !disabling) return;
  const target = await auth.getUser(targetUid);
  if (target.customClaims?.role !== "admin") return;
  const admins = await getAdminUsers();
  if (admins.length <= 1) {
    throw new HttpsError("failed-precondition", "Nelze odebrat nebo deaktivovat posledního admina.");
  }
}

export const createCompanyUser = onCall({ region: "europe-west1" }, async request => {
  requireAdmin(request);
  const email = String(request.data?.email ?? "").trim().toLowerCase();
  const displayName = String(request.data?.displayName ?? "").trim();
  const role = parseRole(request.data?.role);
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || displayName.length < 2 || displayName.length > 100) {
    throw new HttpsError("invalid-argument", "Zkontrolujte jméno a e-mail uživatele.");
  }

  let user: UserRecord;
  try {
    user = await auth.createUser({ email, displayName, emailVerified: false, disabled: false });
  } catch (error) {
    throw new HttpsError("already-exists", "Účet s tímto e-mailem již existuje.");
  }

  try {
    await auth.setCustomUserClaims(user.uid, { role });
    await firestore.collection("users").doc(user.uid).set({
      displayName,
      email,
      role,
      disabled: false,
      createdAt: FieldValue.serverTimestamp(),
      createdBy: request.auth!.uid
    });
    const passwordResetLink = await auth.generatePasswordResetLink(email);
    return { uid: user.uid, email, displayName, role, passwordResetLink };
  } catch (error) {
    await auth.deleteUser(user.uid).catch(() => undefined);
    throw new HttpsError("internal", "Účet se nepodařilo bezpečně dokončit. Zkuste to znovu.");
  }
});

export const setCompanyUserRole = onCall({ region: "europe-west1" }, async request => {
  const adminUid = requireAdmin(request);
  const uid = String(request.data?.uid ?? "").trim();
  const role = parseRole(request.data?.role);
  if (!uid) throw new HttpsError("invalid-argument", "Chybí ID uživatele.");
  if (uid === adminUid) throw new HttpsError("failed-precondition", "Vlastní roli nelze změnit.");
  await preventRemovingLastAdmin(uid, role, false);
  const user = await auth.getUser(uid);
  await auth.setCustomUserClaims(uid, { ...(user.customClaims ?? {}), role });
  await firestore.collection("users").doc(uid).set({
    role,
    roleUpdatedAt: FieldValue.serverTimestamp(),
    roleUpdatedBy: adminUid
  }, { merge: true });
  return { uid, role };
});

export const setCompanyUserDisabled = onCall({ region: "europe-west1" }, async request => {
  const adminUid = requireAdmin(request);
  const uid = String(request.data?.uid ?? "").trim();
  const disabled = request.data?.disabled;
  if (!uid || typeof disabled !== "boolean") {
    throw new HttpsError("invalid-argument", "Chybí uživatel nebo stav účtu.");
  }
  if (uid === adminUid && disabled) {
    throw new HttpsError("failed-precondition", "Nemůžete deaktivovat vlastní účet.");
  }
  if (disabled) await preventRemovingLastAdmin(uid, "driver", true);
  await auth.updateUser(uid, { disabled });
  if (disabled) await auth.revokeRefreshTokens(uid);
  await firestore.collection("users").doc(uid).set({
    disabled,
    disabledUpdatedAt: FieldValue.serverTimestamp(),
    disabledUpdatedBy: adminUid
  }, { merge: true });
  return { uid, disabled };
});


export const listCompanyUsers = onCall({ region: "europe-west1" }, async request => {
  requireAdmin(request);
  const users: Array<{
    uid: string;
    email: string | null;
    displayName: string | null;
    role: AppRole;
    disabled: boolean;
    creationTime: string;
  }> = [];
  let pageToken: string | undefined;
  do {
    const page = await auth.listUsers(1000, pageToken);
    for (const user of page.users) {
      const rawRole = user.customClaims?.role;
      const role: AppRole = typeof rawRole === "string" && allowedRoles.includes(rawRole as AppRole)
        ? rawRole as AppRole
        : "driver";
      users.push({
        uid: user.uid,
        email: user.email ?? null,
        displayName: user.displayName ?? null,
        role,
        disabled: user.disabled,
        creationTime: user.metadata.creationTime
      });
    }
    pageToken = page.pageToken;
  } while (pageToken);
  users.sort((a, b) => (a.displayName ?? a.email ?? "").localeCompare(b.displayName ?? b.email ?? "", "cs"));
  return { users };
});
