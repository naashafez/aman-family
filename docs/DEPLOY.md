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

## الإشعارات الفورية (اختياري، ويُنصح به)

مع Firebase يصل تنبيه ولي الأمر فورًا، ويطبّق هاتف الطفل القفل والقواعد الجديدة خلال ثوانٍ. الرسائل لا تحمل أي محتوى، فقط إشارة «حدّث الآن»، والنص يبنيه التطبيق بلغة المستخدم.

1. أنشئ مشروعًا في [Firebase](https://console.firebase.google.com)، ثم أضف تطبيق Android باسم الحزمة `com.amanfamily.app`، وأضف `com.amanfamily.app.dev` أيضًا لنسخة التطوير.
2. **للخادم**: من Project settings ثم Service accounts، أنشئ مفتاحًا خاصًا (ملف JSON). ضعه في `deploy/secrets/fcm.json`، وأضف إلى `.env` السطر `AMAN_FCM_SERVICE_ACCOUNT=/run/secrets/fcm.json`.
3. **للتطبيق**: من Project settings ثم General، انسخ القيم الأربع ومرّرها عند البناء (لا حاجة لملف `google-services.json` داخل المستودع):

```bash
./gradlew :app:bundleRelease \
  -PAMAN_FCM_PROJECT_ID=my-project \
  -PAMAN_FCM_APP_ID=1:1234567890:android:abc123 \
  -PAMAN_FCM_API_KEY=AIza... \
  -PAMAN_FCM_SENDER_ID=1234567890
```

في GitHub Actions ضعها في Secrets بالأسماء نفسها.

دون Firebase يعمل كل شيء أيضًا: يزامن هاتف الطفل كل 30 إلى 60 ثانية، ويتحقق هاتف ولي الأمر من التنبيهات كل 15 دقيقة.

## المكالمات الصوتية والمرئية

- تمر إشارات المكالمة عبر الخادم (`/v1/calls/ws`)، أما الصوت والصورة فيمرّان مباشرة بين الهاتفين، أو عبر خادم TURN المرفق (خدمة `turn` في `docker-compose.yml`) عندما يتعذر الاتصال المباشر.
- المنافذ المطلوبة: `3478` (UDP و TCP) و `49160-49200` (UDP). يفتحها أمر التثبيت في جدار الحماية ufw. إذا كان في لوحة Hostinger جدار حماية خاص بالـ VPS فأضف فيه هذه المنافذ أيضًا.
- يعمل الخادم بعملية واحدة (worker واحد) لأن حالة المكالمات محفوظة في الذاكرة.
- رنين الهاتف عندما يكون التطبيق مغلقًا: هاتف الطفل يبقى متصلًا ما دامت الحماية تعمل. هاتف الأب يرنّ فورًا والتطبيق مغلق فقط بعد تفعيل Firebase (قسم الإشعارات الفورية).

## ترقية قاعدة البيانات

عند تشغيل نسخة جديدة من الخادم تُنشأ الجداول الجديدة وتُضاف الأعمدة الجديدة تلقائيًا (إضافة فقط، دون حذف أو تعديل بيانات). خذ نسخة احتياطية قبل كل تحديث كما في القسم التالي.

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

التحديث تلقائي: أمر التثبيت يُفعّل مؤقّتًا (`aman-update.timer`) يفحص كل ١٥ دقيقة إن كانت هناك نسخة جديدة، فيبنيها ويشغّلها مع الحفاظ على البيانات. لا حاجة للدخول إلى الخادم.

- تحديث فوري يدويًا: `sudo /usr/local/bin/aman-update`
- سجل التحديثات: `journalctl -u aman-update --since today`
- إيقاف التحديث التلقائي: `sudo systemctl disable --now aman-update.timer`

تُنشأ الجداول الجديدة تلقائيًا عند التشغيل. أي تغيير في أعمدة الجداول الموجودة سيحتاج لاحقًا إلى أداة ترحيل مثل Alembic.

## مواقع أخرى على نفس الخادم

Caddy في هذا الإعداد يستقبل كل الطلبات على المنفذين 80 و443، ويستطيع خدمة مواقع أخرى بجانب أمان العائلة، وكل موقع يحصل على HTTPS تلقائيًا:

1. وجّه نطاق الموقع الجديد (سجل A) إلى عنوان IP للخادم.
2. انسخ `deploy/sites/README.caddy` إلى ملف جديد مثل `deploy/sites/mysite.caddy` وعدّله. ضع ملفات الموقع الثابت في `deploy/www/mysite`.
3. نفّذ: `cd /opt/aman-family/deploy && docker compose restart caddy`
