package eu.clearmail.app.compose

/**
 * With these words people say that they send a file along, in the languages of the app.
 * Words that often mean something else are missing.
 */
internal val attachmentWords: List<String> = listOf(
    // English and German are patterns in ForgottenAttachment.kt.
    // Spanish
    "adjunto", "adjuntos", "adjunta", "adjuntas", "adjuntar", "adjuntarte", "adjuntaros", "adjuntarle", "adjuntado", "adjuntamos",
    "adjunté", "adjuntándote", "en anexo", "como anexo", "en el anexo", "archivo anexo", "documento anexo",
    // French
    "pièce jointe", "pièces jointes", "piece jointe", "pieces jointes", "en pj", "ci-joint", "ci-jointe", "ci-joints", "ci-jointes",
    "ci joint", "en annexe", "fichier joint", "fichiers joints", "document joint", "documents joints", "photo jointe", "photos jointes",
    "je joins", "je vous joins", "je te joins", "joint à ce mail", "joint à ce message", "joints à ce mail", "joints à ce message",
    // Italian
    "allegato", "allegati", "allegata", "allegate", "allego", "alleghiamo", "allegare", "in allegato",
    // Portuguese
    "anexo", "anexos", "anexa", "anexas", "anexado", "anexados", "anexada", "anexadas", "anexar", "anexei", "anexamos", "anexando",
    // Dutch
    "bijlage", "bijlagen", "bijlages", "bijgevoegd", "bijgevoegde", "bijgesloten", "bijgaand", "bijgaande", "aangehecht", "aangehechte",
    "meegestuurd", "meegestuurde",
    // Polish
    "załącznik", "załącznika", "załączniku", "załącznikiem", "załączniki", "załączników", "załącznikach", "załącznikami", "załączam",
    "załączamy", "załączony", "załączona", "załączone", "załączoną", "załączonym", "załączonej", "załączonego", "załączonych",
    "w załączeniu", "dołączam plik", "dołączam pliki", "dołączony plik", "dołączone pliki", "dołączonym pliku",
    // Slovenian
    "priponka", "priponke", "priponki", "priponko", "priponk", "priponkah", "priponkami", "v prilogi", "v prilogah", "prilagam",
    "prilagamo", "pripenjam", "pripenjamo", "priložen", "priložena", "priloženo", "priloženi", "priložene", "priloženem", "priloženega",
    "priloženih", "pripeta datoteka", "pripeto datoteko", "pripete datoteke",
    // Russian
    "вложение", "вложения", "вложении", "вложением", "вложений", "вложениях", "вложенный файл", "вложенном файле", "вложенные файлы",
    "прикрепляю", "прикрепил", "прикрепила", "прикрепили", "прикреплён", "прикреплен", "прикреплено", "прикреплены", "прикреплённый",
    "прикрепленный", "прикреплённом", "прикрепленном", "прилагаю", "прилагается", "прилагаются",
    // Ukrainian
    "вкладення", "вкладенні", "вкладенням", "вкладеннях", "вкладень", "вкладений файл", "вкладеному файлі", "вкладені файли",
    "прикріплюю", "прикріпляю", "прикріпив", "прикріпила", "прикріпили", "прикріплено", "прикріплений", "прикріпленому", "прикріплені",
    "долучаю", "долучено", "додаю файл", "додаю файли", "у додатку до листа", "в додатку до листа",
    // Turkish
    "ekte", "ektedir", "ekteki", "ektekiler", "eklerde", "ekli", "eklidir", "ekli dosya", "ekli dosyada", "ekli dosyayı",
    "e-postanın ekinde", "mailin ekinde", "dosyayı ekledim", "dosyayı ekliyorum", "dosyaları ekledim", "dosyaları ekliyorum",
    "iliştirdim", "iliştiriyorum", "iliştirilmiş", "ilişikte", "ilişikteki", "ilişiktedir",
    // Indonesian
    "lampiran", "lampirannya", "lampiran-lampiran", "terlampir", "dilampirkan", "lampirkan", "melampirkan", "kulampirkan", "attachment",
    // Arabic
    "مرفق", "مرفقة", "مرفقا", "مرفقًا", "مرفقات", "المرفق", "المرفقة", "المرفقات", "بالمرفق", "بالمرفقات", "والمرفق", "ومرفق", "كمرفق",
    "مرفقاً", "أرفقت", "ارفقت", "وأرفقت", "أرفقتُ", "أرفقنا", "أرفق", "ارفق", "سأرفق", "طيه", "طيّه",
    // Hindi
    "अटैचमेंट", "अटैचमेंट्स", "अटैच्मेंट", "अटैचमेन्ट", "अटैच", "अटैच्ड", "संलग्न", "संलग्नक", "संलग्नकों", "अनुलग्नक", "अनुलग्नकों",
    "नत्थी", "साथ में लगी फ़ाइल", "साथ में लगी फाइल", "साथ लगी फ़ाइल", "साथ लगी फाइल", "attached", "attachment", "attachments",
)

/** Chinese does not separate words, so these count wherever they stand. */
internal val attachmentWordsChinese: List<String> = listOf(
    "附件", "附上", "随附", "附档", "见附", "附加文件", "附了文件", "附檔", "隨附", "檢附", "如附", "夾檔", "附加檔案", "夾帶檔案",
)
