package financeos.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import financeos.vk.*;
import financeos.core.Screen;
import java.math.BigDecimal;
import java.time.*;

/** Opt-in test commands; normal bot operations are never redirected here. */
public final class AppVkCommands {
    public static boolean matches(String text) {
        return text!=null && (text.startsWith("/app_link_full ") || text.startsWith("/app_link_edit ") || text.startsWith("/app_link_main ") || text.startsWith("/app_link ") || text.equals("/app_test") || text.startsWith("/app_test_expense "));
    }
    public static BotReply handle(AppService service,VkEvent event) throws Exception {
        String text=event.text(),answer;
        try {
            if(text.startsWith("/app_link_full ")) {
                service.confirm(text.substring(15).strip(),event.userId(),event.peerId(),AppService.MAIN,true,true);
                answer="✅ Полное управление бюджетом в приложении разрешено: операции, планы, разделы, долги, цели и регулярные платежи.\nИзменения общие с VK. Вернитесь в приложение и нажмите «Проверить подключение».";
            } else if(text.startsWith("/app_link_edit ")) {
                service.confirm(text.substring(15).strip(),event.userId(),event.peerId(),AppService.MAIN,true);
                answer="✅ Редактирование операций в приложении разрешено. Можно менять дату, сумму и комментарий. Баланс и связанные остатки пересчитываются.\nВернитесь в приложение и нажмите «Проверить подключение».";
            } else if(text.startsWith("/app_link_main ")) {
                service.confirm(text.substring(15).strip(),event.userId(),event.peerId(),AppService.MAIN);
                answer="✅ Основной бюджет подключён для просмотра. Баланс, планы и операции доступны в приложении.\nЗапись из приложения выключена. Вернитесь в приложение и нажмите «Проверить подключение».";
            } else if(text.startsWith("/app_link ")) {
                service.confirm(text.substring(10).strip(),event.userId(),event.peerId());
                answer="✅ Приложение подключено к отдельному тестовому бюджету.\nВернитесь в приложение и нажмите «Проверить подключение».\nЛичные финансовые данные не подключены.";
            } else if(text.equals("/app_test")) {
                answer="🧪 Тестовый бюджет приложения\nДля проверки синхронизации: /app_test_expense 1, проверка\nЭта команда меняет только отдельный тестовый бюджет. Обычные кнопки бота продолжают работать с вашим бюджетом.";
            } else {
                String[] parts=text.substring(18).split(",",2);
                long kopecks=new BigDecimal(parts[0].strip()).movePointRight(2).longValueExact();
                var input=new ObjectMapper().createObjectNode().put("requestId","vk_"+financeos.cloud.CloudVkIngress.eventId(event))
                        .put("kind","expense").put("kopecks",kopecks).put("section","Питание")
                        .put("category","Проверка VK").put("comment",parts.length>1?parts[1].strip():"Проверка синхронизации")
                        .put("date",LocalDate.now(ZoneId.of("Europe/Moscow")).toString()).put("expectedRevision",service.testRevision(event.userId(),event.peerId()));
                var snapshot=service.writeFromVk(event.userId(),event.peerId(),input);
                answer="🧪 Расход сохранён только в тестовом бюджете приложения.\nНажмите «Обновить» в приложении. Версия · "+snapshot.path("revision").asLong();
            }
        } catch(AppService.Failure | ArithmeticException | NumberFormatException invalid) {
            answer="⚠️ Подключение или тестовое действие не выполнено. Проверьте код (он действует 10 минут) либо сумму. Личные данные не изменены.";
        }
        return new BotReply(answer,Screen.MAIN);
    }
}
