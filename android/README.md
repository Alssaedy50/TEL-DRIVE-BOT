# تطبيق ناقل (Kotlin + Jetpack Compose)

تطبيق أندرويد أصلي بواجهة عربية كاملة (RTL) وأزرار وأيقونات صغيرة مرتبة، متصل بالمحرك السحابي (teledrive-cloud-engine) وبوت تليجرام واحد مشترك.

## خطوات التشغيل
1. ضع ملف google-services.json من مشروع Firebase داخل مجلد app/.
2. عدّل القيمتين في ملف app/build.gradle.kts:
   - API_BASE_URL: رابط الخادم السحابي المجاني (Hugging Face Space أو VPS).
   - GOOGLE_WEB_CLIENT_ID: معرف عميل OAuth من Google Cloud Console (وضع الإنتاج).
3. افتح المشروع في Android Studio وابنِ نسخة APK لمشاركتها مع أصدقائك (حتى 50 عضواً).
