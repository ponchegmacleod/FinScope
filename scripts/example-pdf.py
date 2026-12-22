"""Create the artificial two-page layout fixture. No bank file or network input."""
from decimal import Decimal
from pathlib import Path
import sys
from reportlab.pdfgen.canvas import Canvas
from reportlab.lib.colors import HexColor
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

out = Path(__file__).resolve().parents[1] / "samples" / "TEST-layout-Belarusbank.pdf"
pdfmetrics.registerFont(TTFont("Body",sys.argv[1] if len(sys.argv)>1 else "DejaVuSans.ttf"))
pdf = Canvas(str(out),pagesize=(595,842),invariant=True)
pdf.setTitle("FinScope • Учебный макет")
ink, slate, mint = "#182636","#516882","#166F58"
def label(x,y,s,size=8,color=ink,center=False):
    pdf.setFillColor(HexColor(color))
    pdf.setFont("Body",size)
    (pdf.drawCentredString if center else pdf.drawString)(x,842-y,s)

def rectangle(x,y,w,h,fill=None):
    if fill: pdf.setFillColor(HexColor(fill))
    pdf.setStrokeColor(HexColor("#ADBECE"))
    pdf.setLineWidth(0.35)
    pdf.rect(x,842-y-h,w,h,stroke=1,fill=bool(fill))

xs=[10,84.3,135.2,180,298,363.1,396.7,431.3,475.1,518.9,562.6,585]
def row(y,h,items,header=False):
    for i,cell in enumerate(items):
        x,w=xs[i],xs[i+1]-xs[i]
        rectangle(x,y,w,h,"#EAF1F5" if header else None)
        lines=cell.split("|")
        f=min([6.7 if not header else 6.1]+[(w-3)/max(1,pdfmetrics.stringWidth(s,"Body",1)) for s in lines])
        for j,s in enumerate(lines):
            label(x+w/2,y+h/2+2+(j-(len(lines)-1)/2)*8,s,f,ink,True)
def title(y):
    row(y,44,["Номер карты","Дата|и время|совершения|операции","Дата|и время|отражения|операции|по счету",
        "Наименование операции","Место|совершения|операции","Валюта|операции","Приход/|Расход","Сумма в|валюте|операции","Сумма в|валюте|счета","Остаток|после|операции","MCC"],True)

label(16,34,"FinScope   /   ПРИМЕР ДЛЯ ТЕСТИРОВАНИЯ",11,mint)
label(16,65,"Выписка по счету",16)
label(16,86,"за период 01.04.2026 - 30.04.2026",10)
label(16,140,"Вымышленные данные. Документ предназначен только для проверки импорта.",9,slate)
label(16,166,"Контрольный пример с переходом на вторую страницу, разными датами и валютами.",9,slate)
for i,s in enumerate(["Валюта счета: BYN","Остаток на начало периода: 100.00","Остаток на конец периода: 595.40",
                      "Зачислено за период: 705.00","Сумма расходных операций за период: 209.60"]):
    label(16,241+i*19,s,9)
title(372)
balance=Decimal("100.00")
def tx(y,day,booked,kind,shop,amount,cc="BYN",original=None,mcc="",card=True):
    global balance
    balance+=Decimal(amount)
    row(y,28,["0000 00** **** 1234" if card else "",f"{day:02d}.04.2026|11:05",f"{booked:02d}.04.2026|19:10",
        kind,shop,cc,"Расход" if amount.startswith("-") else "Приход",original or amount.lstrip("-"),amount.lstrip("-"),str(balance),mcc])

tx(416,2,2,"Зачисление зарплаты","", "700.00",card=False)
tx(444,3,4,"Оплата товаров и услуг","Магазин/ Минск|- Пример","-20.00",mcc="5411")
tx(472,6,8,"Оплата товаров и услуг","Test Coffee/|Варшава","-185.00","EUR","50.00","5812")
tx(500,11,11,"Возврат","Магазин/ Минск","5.00",mcc="5411")
label(16,807,"Учебный макет     •     1 / 2",8,mint)
pdf.showPage()
title(10)
tx(54,22,22,"Плата за перевод средств с|карты на карту","Тест Банк/|Минск","-4.60")
assert balance==Decimal("595.40")
label(16,807,"Учебный макет     •     2 / 2",8,mint)
pdf.showPage()
pdf.save()
