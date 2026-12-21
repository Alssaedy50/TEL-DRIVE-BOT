---
title: Naqel Cloud Engine
emoji: ☁️
colorFrom: blue
colorTo: teal
sdk: docker
app_port: 7860
pinned: false
---

# محرك النقل السحابي — ناقل (Naqel Cloud Engine)

خادم خلفي نظيف وخفيف يعمل داخل حاوية Docker مخصص لتطبيق أندرويد (Kotlin) وبوت تليجرام واحد مشترك، مصمم للعمل مجاناً لما يصل إلى 50 مستخدماً مع دعم بث ملفات تليجرام التي تتجاوز 1 جيجابايت مباشرة إلى Google Drive بدون حفظها على القرص.

## المتغيرات المطلوبة فقط في Hugging Face Secrets (4 متغيرات)
- **TELEGRAM_BOT_TOKEN**: توكن البوت المشترك من BotFather.
- **GOOGLE_CLIENT_SECRET**: سر عميل OAuth من Google Cloud Console.
- **FIREBASE_SERVICE_ACCOUNT_JSON**: محتوى ملف مفتاح حساب الخدمة من Firebase Console.
- **ADMIN_EMAIL**: بريدك الإلكتروني في جوجل لإدارة الأصدقاء الـ 50 من داخل التطبيق.

*(ملاحظة: قيم TELEGRAM_API_ID و TELEGRAM_API_HASH و GOOGLE_CLIENT_ID مدمجة افتراضياً من نظامك السابق، ويمكنك إضافة TOKEN_ENCRYPTION_KEY اختيارياً لتشفير مخصص).*
