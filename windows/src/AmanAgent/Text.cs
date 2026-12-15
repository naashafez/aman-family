using System.Globalization;

namespace AmanAgent;

/// <summary>The computer's texts in Arabic, English and Turkish (Windows display language decides).</summary>
public static class T
{
    private static readonly string Lang = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName is "ar" or "tr" ? CultureInfo.CurrentUICulture.TwoLetterISOLanguageName : "en";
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

    public static string Get(string key, params object[] args)
    {
        if (!S.TryGetValue(key, out var v)) return key;
        var s = Lang switch { "ar" => v.Ar, "tr" => v.Tr, _ => v.En };
        return args.Length > 0 ? string.Format(s, args) : s;
    }

    public static string Minutes(int m) => m >= 60 ? Get("hours_minutes", m / 60, m % 60) : Get("minutes", m);
}
