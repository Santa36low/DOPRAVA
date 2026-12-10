# Doprava – Android

Základní offline aplikace pro evidenci činností řidiče kamionu.

## Obsah této verze
- Činnosti: Jízda, Nákladka, Výkladka, Pauza a Cesta domů.
- Jedna aktivní činnost; opětovné klepnutí ji ukončí.
- Lokální SQLite databáze pro činnosti, tankování a body GPS trasy.
- Časovač HH:MM:SS.
- Při jízdě se pokouší zaznamenávat body trasy přes foreground location service.
- GitHub Actions workflow pro sestavení debug APK.

## Důležité
Jde o počáteční funkční základ, nikoli dokončenou aplikaci. Vyžaduje kontrolu oprávnění polohy v Androidu. Současná verze ještě nemá vyhledávání firem v okolí, ruční výběr místa v mapě, kompletní editaci všech polí záznamu ani export/import. Záznam polohy na pozadí závisí na udělených oprávněních a nastavení baterie telefonu.

## Firestore a uživatelské role

Aplikace používá jednu firemní databázi. Role jsou uloženy jako Firebase Authentication custom claims:
- `driver` – vlastní data;
- `management` – čtení dat všech řidičů;
- `admin` – čtení a správa všech účtů a dat.

Role se nesmí nastavovat z Android klienta ani z běžného dokumentu Firestore. Nastavují je pouze důvěryhodné Cloud Functions / Admin SDK.

### Registrace a správa rolí

Uživatelé se registrují přímo v Android aplikaci stávajícím formulářem (e-mail + vlastní heslo). Registrace sama nevytváří administrátorská oprávnění; nový účet má výchozí přístup řidiče. Admin v aplikaci pouze přiřazuje role již registrovaným účtům. Aplikace neposílá odkazy pro nastavení hesla a admin žádná hesla nezadává ani nezná.

### Nasazení backendu

1. Nainstaluj Firebase CLI a přihlas se účtem s oprávněními k projektu `doprava-37667`.
2. V kořeni repozitáře spusť `firebase use doprava-37667` (pokud projekt není nastaven jako výchozí).
3. V adresáři `functions` spusť `npm install` a `npm run build`.
4. Vrať se do kořene a spusť `firebase deploy --only functions,firestore:rules`.
5. Ověř v Firebase Console, že byly nasazeny callable funkce: `listCompanyUsers`, `setCompanyUserRole`, `setCompanyUserDisabled`.

### Nastavení prvního admina

1. Nejdříve vytvoř nebo ověř existující Firebase Authentication účet prvního správce.
2. Vygeneruj si mimo repozitář service-account klíč Firebase Admin SDK (Project settings → Service accounts). Klíč nikdy necommituj.
3. Nastav proměnnou `GOOGLE_APPLICATION_CREDENTIALS` na cestu k tomuto souboru.
4. Spusť z kořene repozitáře:
   `node scripts/set-admin.mjs admin@firma.cz`
5. V aplikaci se odhlaš a znovu přihlas, aby se načetl nový ID token s rolí admin.

### Bezpečnostní poznámky

- Service-account klíč nepatří do APK, repozitáře ani do sdíleného úložiště.
- Vypnutí účtu revokuje obnovovací tokeny Firebase Authentication.
- První admin musí být nastaven důvěryhodným provozovatelem Firebase projektu.
- Nasazení pravidel a funkcí je samostatný krok; samotný commit v GitHubu nic nenasazuje do Firebase.
- Správa rolí v Android UI a přehled firemních dat jsou samostatné klientské části a musí být ověřeny po nasazení backendu.
