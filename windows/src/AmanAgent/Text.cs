using System.Globalization;

namespace AmanAgent;

/// <summary>The computer's texts in Arabic, English and Turkish (Windows display language decides).</summary>
public static class T
{
    private static readonly string Lang = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName is "ar" or "tr" or "es" or "fr" or "ru" ? CultureInfo.CurrentUICulture.TwoLetterISOLanguageName : "en";
    public static bool Rtl => Lang == "ar";

    private static readonly Dictionary<string, (string En, string Ar, string Tr)> S = new()
    {
        ["app"] = ("AMAN Family", "أمان العائلة", "AMAN Aile"),
        ["setup_title"] = ("Connect this computer", "ربط هذا الكمبيوتر", "Bu bilgisayarı bağla"),
        ["setup_intro"] = ("In the parent app, open the child's page and create a pairing code. Enter it here. Windows will ask for administrator approval once.",
            "في تطبيق ولي الأمر افتح صفحة الطفل وأنشئ رمز ربط، ثم اكتبه هنا. سيطلب Windows موافقة المسؤول مرة واحدة.",
            "Ebeveyn uygulamasında çocuğun sayfasını açıp bir eşleştirme kodu oluşturun ve buraya girin. Windows bir kez yönetici onayı isteyecek."),
        ["code"] = ("Pairing code (8 digits)", "رمز الربط (8 أرقام)", "Eşleştirme kodu (8 rakam)"),
        ["device_name"] = ("Name of this computer", "اسم هذا الكمبيوتر", "Bu bilgisayarın adı"),
        ["connect"] = ("Connect", "ربط", "Bağla"),
        ["need_admin"] = ("Run this program as administrator (right-click → Run as administrator) to install the protection.",
            "شغّل البرنامج كمسؤول (زر الفأرة الأيمن ← تشغيل كمسؤول) لتثبيت الحماية.",
            "Korumayı kurmak için programı yönetici olarak çalıştırın (sağ tık → Yönetici olarak çalıştır)."),
        ["child_admin_warning"] = ("Important: the child's Windows account must be a standard account, not an administrator, or the protection can be removed.",
            "مهم: يجب أن يكون حساب الطفل في Windows حسابًا عاديًا وليس مسؤولًا، وإلا يمكن إزالة الحماية.",
            "Önemli: Çocuğun Windows hesabı yönetici değil standart hesap olmalıdır; aksi halde koruma kaldırılabilir."),
        ["paired"] = ("Done! This computer now follows {0}'s rules.", "تم! هذا الكمبيوتر يتبع الآن قواعد {0}.", "Tamam! Bu bilgisayar artık {0} kurallarına uyuyor."),
        ["bad_code"] = ("The code is wrong or expired. Create a new one in the parent app.", "الرمز غير صحيح أو انتهت صلاحيته. أنشئ رمزًا جديدًا من تطبيق ولي الأمر.", "Kod yanlış veya süresi doldu. Ebeveyn uygulamasında yeni bir kod oluşturun."),
        ["network"] = ("No internet connection to the AMAN server.", "لا يوجد اتصال بخادم أمان.", "AMAN sunucusuna bağlantı yok."),
        ["locked"] = ("This computer is locked by your parents", "قفل والداك هذا الكمبيوتر", "Bu bilgisayar ailen tarafından kilitlendi"),
        ["locked_until"] = ("Locked until {0}", "مقفل حتى {0}", "{0} saatine kadar kilitli"),
        ["limit"] = ("Your computer time for today is over", "انتهى وقتك على الكمبيوتر لهذا اليوم", "Bugünkü bilgisayar süren bitti"),
        ["schedule"] = ("{0} time: the computer is resting", "وقت {0}: الكمبيوتر في راحة", "{0} zamanı: bilgisayar dinleniyor"),
        ["bedtime"] = ("Bedtime", "النوم", "Uyku"),
        ["study"] = ("Study", "الدراسة", "Ders"),
        ["exam"] = ("Exams", "الامتحانات", "Sınav"),
        ["custom"] = ("Quiet", "الهدوء", "Sessiz"),
        ["have_code"] = ("I have an unlock code", "لدي رمز فتح", "Kilit açma kodum var"),
        ["ask_code"] = ("Ask my parents for a code", "اطلب رمزًا من والديّ", "Ailemden kod iste"),
        ["ask_time"] = ("Ask for 30 more minutes", "اطلب 30 دقيقة إضافية", "30 dakika daha iste"),
        ["asked"] = ("Sent to your parents ✓", "أُرسل إلى والديك ✓", "Ailene gönderildi ✓"),
        ["parent_pin"] = ("Parent PIN", "رمز ولي الأمر", "Ebeveyn PIN'i"),
        ["open"] = ("Open", "فتح", "Aç"),
        ["wrong"] = ("Wrong code", "رمز خاطئ", "Yanlış kod"),
        ["closed_app"] = ("{0} was closed by AMAN Family", "أغلق أمان العائلة {0}", "{0}, AMAN Aile tarafından kapatıldı"),
        ["left"] = ("Time left today: {0}", "الوقت المتبقي اليوم: {0}", "Bugün kalan süre: {0}"),
        ["unlimited"] = ("No daily limit", "بلا حد يومي", "Günlük sınır yok"),
        ["minutes"] = ("{0} min", "{0} د", "{0} dk"),
        ["hours_minutes"] = ("{0} h {1} min", "{0} س {1} د", "{0} sa {1} dk"),
        ["five_left"] = ("5 minutes left on the computer today", "بقيت 5 دقائق على الكمبيوتر اليوم", "Bugün bilgisayarda 5 dakika kaldı"),
        ["remove"] = ("Remove protection (parent)", "إزالة الحماية (ولي الأمر)", "Korumayı kaldır (ebeveyn)"),
        ["remove_confirm"] = ("Enter the parent PIN to remove AMAN Family from this computer.", "أدخل رمز ولي الأمر لإزالة أمان العائلة من هذا الكمبيوتر.", "AMAN Aile'yi bu bilgisayardan kaldırmak için ebeveyn PIN'ini girin."),
        ["protected_by"] = ("Protected by AMAN Family", "محمي بواسطة أمان العائلة", "AMAN Aile tarafından korunuyor"),
        ["service_missing"] = ("The protection service is not running. Ask a parent to reinstall AMAN Family.", "خدمة الحماية لا تعمل. اطلب من أحد والديك إعادة تثبيت أمان العائلة.", "Koruma hizmeti çalışmıyor. Bir ebeveynden AMAN Aile'yi yeniden kurmasını isteyin."),
    };

    private static readonly Dictionary<string, (string Es, string Fr, string Ru)> More = new()
    {
        ["app"] = ("AMAN Familia", "AMAN Famille", "AMAN Семья"),
        ["setup_title"] = ("Conectar este ordenador", "Connecter cet ordinateur", "Подключить этот компьютер"),
        ["setup_intro"] = ("En la app de los padres, abre la página del niño y crea un código de vinculación. Escríbelo aquí. Windows pedirá permiso de administrador una vez.", "Dans l'appli parent, ouvrez la page de l'enfant et créez un code de liaison. Saisissez-le ici. Windows demandera une fois l'autorisation administrateur.", "В приложении родителя откройте страницу ребёнка и создайте код привязки. Введите его здесь. Windows один раз запросит права администратора."),
        ["code"] = ("Código de vinculación (8 dígitos)", "Code de liaison (8 chiffres)", "Код привязки (8 цифр)"),
        ["device_name"] = ("Nombre de este ordenador", "Nom de cet ordinateur", "Имя этого компьютера"),
        ["connect"] = ("Conectar", "Connecter", "Подключить"),
        ["need_admin"] = ("Ejecuta este programa como administrador (clic derecho → Ejecutar como administrador) para instalar la protección.", "Lancez ce programme en administrateur (clic droit → Exécuter en tant qu'administrateur) pour installer la protection.", "Запустите программу от имени администратора (правый клик → Запуск от имени администратора), чтобы установить защиту."),
        ["child_admin_warning"] = ("Importante: la cuenta de Windows del niño debe ser estándar, no de administrador, o podrá quitar la protección.", "Important : le compte Windows de l'enfant doit être standard, pas administrateur, sinon la protection peut être retirée.", "Важно: учётная запись ребёнка в Windows должна быть обычной, не администратором, иначе защиту можно удалить."),
        ["paired"] = ("¡Listo! Este ordenador sigue ahora las reglas de {0}.", "C'est fait ! Cet ordinateur suit maintenant les règles de {0}.", "Готово! Этот компьютер теперь следует правилам для {0}."),
        ["bad_code"] = ("El código es incorrecto o caducó. Crea uno nuevo en la app de los padres.", "Le code est faux ou expiré. Créez-en un nouveau dans l'appli parent.", "Код неверный или истёк. Создайте новый в приложении родителя."),
        ["network"] = ("Sin conexión a internet con el servidor de AMAN.", "Pas de connexion Internet au serveur AMAN.", "Нет подключения к серверу AMAN."),
        ["locked"] = ("Tus padres han bloqueado este ordenador", "Cet ordinateur est verrouillé par tes parents", "Родители заблокировали этот компьютер"),
        ["locked_until"] = ("Bloqueado hasta las {0}", "Verrouillé jusqu'à {0}", "Заблокировано до {0}"),
        ["limit"] = ("Se acabó tu tiempo de ordenador por hoy", "Ton temps d'ordinateur est fini pour aujourd'hui", "Время за компьютером на сегодня закончилось"),
        ["schedule"] = ("Hora de {0}: el ordenador descansa", "Moment {0} : l'ordinateur se repose", "{0}: компьютер отдыхает"),
        ["bedtime"] = ("dormir", "coucher", "Время сна"),
        ["study"] = ("estudiar", "devoirs", "Учёба"),
        ["exam"] = ("exámenes", "examens", "Экзамены"),
        ["custom"] = ("calma", "calme", "Тихий час"),
        ["have_code"] = ("Tengo un código de desbloqueo", "J'ai un code de déverrouillage", "У меня есть код разблокировки"),
        ["ask_code"] = ("Pedir un código a mis padres", "Demander un code à mes parents", "Попросить код у родителей"),
        ["ask_time"] = ("Pedir 30 minutos más", "Demander 30 minutes de plus", "Попросить ещё 30 минут"),
        ["asked"] = ("Enviado a tus padres ✓", "Envoyé à tes parents ✓", "Отправлено родителям ✓"),
        ["parent_pin"] = ("PIN parental", "Code parent", "PIN родителя"),
        ["open"] = ("Abrir", "Ouvrir", "Открыть"),
        ["wrong"] = ("Código incorrecto", "Code incorrect", "Неверный код"),
        ["closed_app"] = ("AMAN Familia cerró {0}", "{0} a été fermé par AMAN Famille", "AMAN Семья закрыла {0}"),
        ["left"] = ("Tiempo restante hoy: {0}", "Temps restant aujourd'hui : {0}", "Осталось сегодня: {0}"),
        ["unlimited"] = ("Sin límite diario", "Pas de limite quotidienne", "Без дневного лимита"),
        ["minutes"] = ("{0} min", "{0} min", "{0} мин"),
        ["hours_minutes"] = ("{0} h {1} min", "{0} h {1} min", "{0} ч {1} мин"),
        ["five_left"] = ("Quedan 5 minutos de ordenador hoy", "Plus que 5 minutes d'ordinateur aujourd'hui", "Осталось 5 минут за компьютером на сегодня"),
        ["remove"] = ("Quitar la protección (padres)", "Retirer la protection (parent)", "Снять защиту (родитель)"),
        ["remove_confirm"] = ("Introduce el PIN parental para quitar AMAN Familia de este ordenador.", "Saisissez le code parent pour retirer AMAN Famille de cet ordinateur.", "Введите PIN родителя, чтобы удалить AMAN Семья с этого компьютера."),
        ["protected_by"] = ("Protegido por AMAN Familia", "Protégé par AMAN Famille", "Под защитой AMAN Семья"),
        ["service_missing"] = ("El servicio de protección no está funcionando. Pide a un padre que reinstale AMAN Familia.", "Le service de protection ne fonctionne pas. Demande à un parent de réinstaller AMAN Famille.", "Служба защиты не работает. Попроси родителя переустановить AMAN Семья."),
    };

    public static string Get(string key, params object[] args)
    {
        if (!S.TryGetValue(key, out var v)) return key;
        More.TryGetValue(key, out var m);
        var s = Lang switch
        {
            "ar" => v.Ar, "tr" => v.Tr,
            "es" => m.Es ?? v.En, "fr" => m.Fr ?? v.En, "ru" => m.Ru ?? v.En,
            _ => v.En,
        };
        return args.Length > 0 ? string.Format(s, args) : s;
    }

    public static string Minutes(int m) => m >= 60 ? Get("hours_minutes", m / 60, m % 60) : Get("minutes", m);
}
