# نشر الخادم

## المتطلبات

- خادم Linux بذاكرة 1 GB على الأقل، وعليه Docker وDocker Compose.
- نطاق فرعي، مثل `api.example.com`، يشير سجل A فيه إلى عنوان IP الخادم.

## الخطوات

```bash
git clone https://github.com/naashafez/aman-family.git /opt/aman
cd /opt/aman/deploy
cp .env.example .env
nano .env        # أكمل AMAN_DOMAIN وPOSTGRES_PASSWORD وBACKUP_PASSPHRASE
docker compose up -d --build
curl https://api.example.com/v1/health
```

يصدر Caddy شهادة HTTPS تلقائيًا.

لوحة تحكم الويب لأولياء الأمور تعمل من الخادم نفسه على `https://api.example.com/app/`، ولا تحتاج استضافة منفصلة. الدخول إليها بحساب ولي الأمر نفسه المستخدم في التطبيق.

## ربط التطبيق بالخادم

يُبنى التطبيق بعنوان الخادم:

```bash
cd android
./gradlew :app:bundleRelease -PAMAN_API_URL=https://api.example.com/
```

## التوقيع للنشر

أنشئ مفتاح التوقيع مرة واحدة واحفظه في مكان آمن. إن ضاع لا يمكن تحديث التطبيق على Google Play.

```bash
keytool -genkeypair -v -keystore aman-release.jks -alias aman -keyalg RSA -keysize 4096 -validity 10000
export AMAN_KEYSTORE_FILE=$PWD/aman-release.jks AMAN_KEYSTORE_PASSWORD=... AMAN_KEY_ALIAS=aman AMAN_KEY_PASSWORD=...
./gradlew :app:bundleRelease -PAMAN_API_URL=https://api.example.com/
```

## لوحة الإدارة والدعم والاشتراكات

- **لوحة الإدارة**: على `https://api.example.com/app/#/admin`. فيها الإحصاءات وتذاكر الدعم والرد عليها وقائمة العائلات. لتفعيلها ضع في `.env` رمزًا طويلًا: `AMAN_ADMIN_TOKEN=$(openssl rand -hex 24)`. إذا تُرك الرمز فارغًا تبقى واجهة الإدارة معطلة بالكامل.
- **الاشتراكات**: تعمل حاليًا في وضع تجريبي (`AMAN_BILLING_PROVIDER=test`)، فلا يُخصم أي مبلغ. للنجاح استخدم البطاقة `4242424242424242`، وأي رقم ينتهي بـ `0002` يُرفض. ربط مزود دفع حقيقي (مثل Stripe أو iyzico أو Google Play Billing) يحتاج حسابك لدى المزود، وهو مرحلة لاحقة.
- **حد الخطة المجانية**: `AMAN_FREE_CHILD_LIMIT=1` يسمح بطفل واحد دون اشتراك. إذا تُرك فارغًا يبقى كل شيء مجانيًا.

## الإشعارات الفورية (اختياري)

1. أنشئ مشروعًا في Firebase، ومنه حساب خدمة (Service Account) بصلاحية Firebase Cloud Messaging.
2. ضع ملف JSON في `deploy/secrets/fcm.json`، ثم أضف إلى `.env` السطر `AMAN_FCM_SERVICE_ACCOUNT=/run/secrets/fcm.json`.
3. ربط التطبيق بـ Firebase يحتاج ملف `google-services.json` من مشروعك، وهو المرحلة التالية من التطوير.

دون Firebase تعمل الإشعارات داخل التطبيق، ويتحقق هاتف ولي الأمر من التنبيهات الجديدة كل 15 دقيقة.

## النسخ الاحتياطي المشفر

```bash
./backup.sh                                    # نسخة مشفرة AES-256 في deploy/backups/ ويُحتفظ بآخر 14 نسخة
./restore.sh backups/aman-2026...sql.gz.enc    # استعادة، بعد طلب تأكيد
```

جدولة يومية عبر `crontab -e`:

```
17 3 * * * cd /opt/aman/deploy && ./backup.sh >> backup.log 2>&1
```

انسخ ملفات `backups/` إلى مكان خارج الخادم، مثل تخزين سحابي. عبارة المرور `BACKUP_PASSPHRASE` ضرورية للاستعادة، فاحفظها بعيدًا عن الخادم.

## التحديث

```bash
cd /opt/aman && git pull && cd deploy && docker compose up -d --build
```

تُنشأ الجداول الجديدة تلقائيًا عند التشغيل. أي تغيير في أعمدة الجداول الموجودة سيحتاج لاحقًا إلى أداة ترحيل مثل Alembic.
