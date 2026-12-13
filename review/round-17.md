идти можно

1. **БОЕВАЯ — Cancel оставляет активное перетаскивание после закрытия диалога.**

   [ColumnsDialog.tsx:105](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/ColumnsDialog.tsx:105): очистка зависит от `drag.active`, закрытие диалога его не сбрасывает.

   Воспроизведено: начать перетаскивание, удерживая мышь перейти клавиатурой на Cancel и активировать его. Диалог закрывается, но остаётся курсор `grabbing` и обработчик, перехватывающий Escape на странице. После повторного открытия появляется старая плашка. Нужно сбрасывать жест при закрытии.

2. **БОЕВАЯ — второй палец завершает перетаскивание первого.**

   [ColumnsDialog.tsx:147](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/ColumnsDialog.tsx:147): `pointerup` применяет перестановку без проверки `pointerId`; идентификатор начавшего жест указателя вообще не сохраняется.

   Воспроизведено: первым пальцем потянуть CWD вверх, вторым нажать и отпустить переключатель Workspace. Отпускание второго пальца применяет перестановку, хотя первый продолжает удерживать ручку. Нужно привязать весь жест к одному указателю.

3. **БОЕВАЯ — тест Escape пропускает закрытие диалога вместо отмены жеста.**

   [ColumnsDialog.test.tsx:55](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/ColumnsDialog.test.tsx:55): `onClose` пустой; [событие:63](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/ColumnsDialog.test.tsx:63) отправляется непосредственно в `window`.

   Независимая мутация удаления только `stopPropagation()` оставила **5/5 тестов зелёными**. При такой регрессии Escape из сфокусированной кнопки отменит жест и одновременно закроет диалог. Нужны событие от элемента диалога и проверка отсутствия `onClose`. Это повтор области чувствительности тестов из [раунда 10](/Users/esinev/svn/herdr-watch/review/round-10.md:3): пробел критериев проверки.

Логика [зазоров и перестановки](/Users/esinev/svn/herdr-watch/frontend/src/components/sessions/ColumnsDialog.tsx:25) согласована, включая оба собственных зазора и края списка. В изолированном jsdom-прогоне пять тестов прошли; все пять заявленных мутаций вызвали падения. Дополнительно проверены `pointercancel`, Escape от элемента диалога и защита кнопок/переключателей. Typecheck чист. Клавиатурные кнопки сохранили доступные названия.

Обязательные проверки плана по исходникам подтверждены: общее экранирование [CLI](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/HerdrControl.java:223) и [SSH](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/source/SocketDuplex.java:109), запрет restore при [неопознанном агенте](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionActions.java:314), отсечение старой конфигурации [регистратором](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/SessionRecorder.java:76) и [проверкой свежести](/Users/esinev/svn/herdr-watch/backend/src/main/java/com/payneteasy/herdrwatch/sessions/HostFreshness.java:24). Diff не затрагивает серверные действия, клиентские контракты, киоск, зависимости или native-регистрации. Живые сессии не использовал.

### Не проверено

- Реальная мышь, сенсор и экранный диктор: проверены исходники и jsdom; запись экрана и протокол Chrome не предоставлены.
- Отдельная запись раунда 17: найденный [журнал заканчивается раундом 16](/Users/esinev/svn/herdr-watch/openspec/changes/archive/2026-12-13-add-session-archive/journal.md:314). Заявления раунда сверял с запросом, кодом и тестами.