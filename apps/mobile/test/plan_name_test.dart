import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:xmu_sports_booking/local/plan_editor.dart';

void main() {
  const venues = [
    {
      'stadium_id': 16,
      'venue_id': 14,
      'category_id': 8,
      'stadium_name': '翔安校区健身房',
      'project_name': '健身房'
    },
    {
      'stadium_id': 12,
      'venue_id': 15,
      'category_id': 9,
      'stadium_name': '翔安体育馆',
      'project_name': '羽毛球'
    },
  ];
  Future<void> open(WidgetTester tester, {Map<String, dynamic>? plan}) async {
    await tester.binding.setSurfaceSize(const Size(720, 2200));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(
        MaterialApp(home: LocalPlanEditor(venues: venues, plan: plan)));
    await tester.pumpAndSettle();
  }

  Finder field(String label) => find.byWidgetPredicate(
      (w) => w is TextField && (w.decoration?.labelText ?? '').endsWith(label));
  String name(WidgetTester tester) =>
      tester.widget<TextField>(field('计划名称')).controller!.text;

  String entryDay(WidgetTester tester) {
    final label =
        tester.widget<TextField>(field('候选时段')).decoration!.labelText!;
    return '周${label[2]}';
  }

  testWidgets('新计划跟随场馆、时段与优先级，保留自定义名称', (tester) async {
    await open(tester);
    final day = entryDay(tester);
    expect(name(tester), '翔安校区健身房 预约 $day');
    final times = field('候选时段');
    await tester.enterText(times, '16:30-18:00，08:00-09:00');
    expect(name(tester), '翔安校区健身房 预约 $day 16:30-18:00、08:00-09:00');
    await tester.enterText(times, '08:00-09:00,16:30-18:00');
    expect(name(tester), '翔安校区健身房 预约 $day 08:00-09:00、16:30-18:00');
    await tester.tap(find.byKey(const ValueKey('plan-venue-翔安校区-16_14_8')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('翔安体育馆（羽毛球）').last);
    await tester.pumpAndSettle();
    expect(name(tester), '翔安体育馆（羽毛球） 预约 $day 08:00-09:00、16:30-18:00');
    await tester.enterText(times, '');
    expect(name(tester), '翔安体育馆（羽毛球） 预约 $day');
    await tester.enterText(field('计划名称'), '我的训练');
    await tester.enterText(times, '17:00-18:00');
    expect(name(tester), '我的训练');
  });

  testWidgets('每周计划合并重复时段，切换监控后只显示当天时段', (tester) async {
    await open(tester);
    await tester.tap(find.text('单次').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('每周').last);
    await tester.pumpAndSettle();
    for (var i = 0; i < 7; i++) {
      await tester.enterText(field('候选时段').at(i), '10:00-11:00');
    }
    expect(name(tester), '翔安校区健身房 预约 周一、周二、周三、周四、周五、周六、周日 10:00-11:00');
    await tester.enterText(field('候选时段').first, '08:00-09:00');
    expect(name(tester),
        '翔安校区健身房 预约 周一 08:00-09:00，周二、周三、周四、周五、周六、周日 10:00-11:00');
    await tester.tap(find.byKey(const ValueKey('execution-mode')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('监控余量').last);
    await tester.pumpAndSettle();
    await tester.enterText(field('候选时段'), '16:30-18:00');
    expect(name(tester), '翔安校区健身房 监控 ${entryDay(tester)} 16:30-18:00');
  });

  testWidgets('相同时段切换监控与预约时立即更新名称', (tester) async {
    await open(tester);
    final day = entryDay(tester);
    await tester.enterText(field('候选时段'), '16:30-18:00');
    expect(name(tester), '翔安校区健身房 预约 $day 16:30-18:00');
    for (final option in ['监控余量', '定时执行']) {
      await tester.tap(find.byKey(const ValueKey('execution-mode')));
      await tester.pumpAndSettle();
      await tester.tap(find.text(option).last);
      await tester.pumpAndSettle();
      final mode = option == '监控余量' ? '监控' : '预约';
      expect(name(tester), '翔安校区健身房 $mode $day 16:30-18:00');
    }
  });

  testWidgets('编辑已有计划不重命名', (tester) async {
    await open(tester, plan: {
      'name': '晚训',
      'venue': Map<String, dynamic>.from(venues.first),
      'repeat': 'ONCE',
      'weekdays': <String, dynamic>{}
    });
    await tester.enterText(field('候选时段'), '16:30-18:00');
    expect(name(tester), '晚训');
  });
}
