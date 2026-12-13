package app.smsworkbench;
import java.math.BigDecimal;
import java.time.*;
/** Carries the existing widget figures unchanged into the new layouts. */
record CardWidgetPresentation(String id,String title,BigDecimal leftToday,BigDecimal dayBudget,BigDecimal spentToday,
    BigDecimal cycleSpend,BigDecimal leftCycle,BigDecimal bill,BigDecimal paid,BigDecimal statement,
    BigDecimal outstanding,Long dueDays,LocalDate due,boolean configured,boolean aggregate) {
    static CardWidgetPresentation from(PaydayPlan.CardToday c) {
        if(c==null)return null;
        return new CardWidgetPresentation(c.cardId(),c.cardLabel(),c.left(),c.dayBudget(),c.spent(),c.cycleSpend(),c.toPayday(),
            c.estimatedBill(),c.paid(),c.statement(),c.outstanding()==null?null:c.outstanding().amount(),c.dueInDays(),c.paymentDate(),c.hasCycle(),false);
    }
    static CardWidgetPresentation from(CardWidgetSummary c,LocalDate today) {
        if(c==null||c.cards()==0)return null;
        boolean ready = c.scheduledCards() > 0 || c.bills() > 0 || c.totalOutstanding() != null || c.cycleSpend().signum() > 0;
        return new CardWidgetPresentation("","Credit Cards",null,null,c.todaySpend(),c.cycleSpend(),null,c.remaining(),null,null,
            c.totalOutstanding(),c.paymentDue()==null?null:Math.max(0,c.paymentDue().toEpochDay()-today.toEpochDay()),c.paymentDue(),ready,true);
    }
    boolean dueSoon(){return dueDays!=null&&dueDays<=3&&bill!=null&&bill.signum()>0;}
}
