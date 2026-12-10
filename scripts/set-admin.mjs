import { applicationDefault, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore, FieldValue } from "firebase-admin/firestore";

const email = process.argv[2]?.trim().toLowerCase();
if (!email) {
  console.error("Použití: GOOGLE_APPLICATION_CREDENTIALS=/cesta/service-account.json node scripts/set-admin.mjs admin@firma.cz");
  process.exit(1);
}

initializeApp({ credential: applicationDefault() });
const auth = getAuth();
const firestore = getFirestore();
const user = await auth.getUserByEmail(email);
await auth.setCustomUserClaims(user.uid, { ...(user.customClaims ?? {}), role: "admin" });
await firestore.collection("users").doc(user.uid).set({
  email: user.email ?? email,
  displayName: user.displayName ?? "",
  role: "admin",
  disabled: user.disabled,
  roleUpdatedAt: FieldValue.serverTimestamp(),
  bootstrapAdmin: true
}, { merge: true });
console.log(`Účet ${email} (${user.uid}) má nyní roli admin. Odhlaste se a znovu přihlaste v aplikaci.`);
