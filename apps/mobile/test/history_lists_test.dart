import 'dart:convert';
import 'dart:async';
import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:xmu_sports_booking/local/local_api.dart';
import 'package:xmu_sports_booking/local/local_app.dart';
import 'package:xmu_sports_booking/core/theme.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late Json home;
  late List<MethodCall> calls;
  List<Json>? serverOrders;
  Completer<void>? firstTimeLookupGate;
  setUp(() {
    calls = [];
    serverOrders = null;
    firstTimeLookupGate = null;
    home = {'authorization': {}, 'permissions': {}, 'plans': [], 'tasks': [],
      'orders': [], 'messages': [], 'venues': []};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(LocalApi.channel, (call) async {
      calls.add(call);
      if (call.method == 'deleteExecutionRecord') {
        (home['tasks'] as List).removeWhere((row) => row['id'] == (call.arguments as Map)['id']);
      }
      if (call.method == 'cancelOrder') {
        (home['orders'] as List).single['audit_status_text'] = '已取消';
        return null;
      }
      if (call.method == 'loadMoreOrders' && serverOrders != null) {
        final current = (home['orders'] as List).cast<Json>();
        home['orders'] = [...current, ...serverOrders!.skip(current.length).take(10)];
        home['orders_has_more'] = (home['orders'] as List).length < serverOrders!.length;
        return jsonEncode(home['orders']);
      }
      if (call.method == 'orderTimes') {
        final gate = firstTimeLookupGate;
        firstTimeLookupGate = null;
        if (gate != null) await gate.future;
        final ids = ((call.arguments as Map)['ids'] as List).cast<String>();
        final result = [for (final id in ids) {'order_id': id, 'booking_times': [
          {'date': '2026-11-14', 'interval_time': '18:30-21:00'}]}];
        for (final row in (home['orders'] as List).cast<Json>()) {
          if (ids.contains(row['order_id'])) row['booking_times'] = result.firstWhere((r) => r['order_id'] == row['order_id'])['booking_times'];
        }
        return jsonEncode(result);
      }
      if (call.method == 'orderEntryPass') { return jsonEncode({'passes':[
        {'date':'2026-11-14','range':'12:00-14:00','area_name':'测试区','payload':'synthetic|entry'}]}); }
      return call.method == 'home' ? jsonEncode(home) : null;
    });
  });
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(LocalApi.channel, null));

  Future<void> open(WidgetTester tester, {double height = 3000, double width = 600}) async {
    tester.view.physicalSize = Size(width, height);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: LocalHomePage()));
    await tester.pumpAndSettle();
  }

  testWidgets('orders fill remaining viewport and show ten before scrolling inside the panel', (tester) async {
    home['orders'] = List.generate(25, (i) => {'order_id': '$i', 'stadium_name': '订单 $i', 'detail': []});
    await open(tester, height: 800);
    await tester.tap(find.text('订单').last);
    await tester.pumpAndSettle();
    final list = find.byKey(const ValueKey('school-orders-list'));
    final panel = find.byKey(const ValueKey('school-orders-panel'));
    int count() => tester.widget<ListView>(list).childrenDelegate.estimatedChildCount!;
    final initial = count();
    expect(initial, 11);
    expect(find.descendant(of: find.byKey(const ValueKey('order-0')),
      matching: find.text('2026-11-14（星期六） 18:30-21:00')), findsOneWidget);
    expect([for (final c in calls.where((c) => c.method == 'orderTimes')) ...((c.arguments as Map)['ids'] as List)],
      List.generate(10, (i) => '$i'));
    expect(calls.where((c) => c.method == 'orderTimes').every((c) => ((c.arguments as Map)['ids'] as List).length <= 2), isTrue);
    final height = tester.getSize(panel).height;
    expect(height, greaterThan(280));
    expect(tester.getBottomLeft(panel).dy, closeTo(tester.getTopLeft(find.byType(NavigationBar)).dy, 1));
    expect(find.byType(Scrollable), findsOneWidget);
    final header = find.text('从学校同步本人订单');
    final headerPosition = tester.getTopLeft(header);
    await tester.drag(header, const Offset(0, -200));
    await tester.pumpAndSettle();
    expect(tester.getTopLeft(header), headerPosition);
    expect(tester.widget<ListView>(list).controller!.offset, 0);
    await tester.pump(const Duration(seconds: 6));
    expect(count(), initial);
    await tester.drag(list, const Offset(0, -1000)); await tester.pumpAndSettle();
    expect(count(), initial + 10);
    await tester.drag(list, const Offset(0, -1400)); await tester.pumpAndSettle();
    expect(count(), initial + 15);
    expect(calls.where((c) => c.method == 'orderTimes').length, 13);
    await tester.drag(list, const Offset(0, -1400)); await tester.pumpAndSettle();
    expect(count(), initial + 15);
    expect(tester.getSize(panel).height, height);
    expect(tester.getTopLeft(header), headerPosition);
    expect(calls.where((c) => c.method == 'syncOrders'), isEmpty);
    tester.view.physicalSize = const Size(600,1000);
    await tester.pumpAndSettle();
    expect(tester.getSize(panel).height, closeTo(height + 200, 1));
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('older school pages are fetched only when scrolling beyond loaded orders', (tester) async {
    serverOrders = List.generate(25, (i) => {'order_id':'page-$i','stadium_name':'场馆 $i',
      'booking_times':[{'date':'2026-11-14','interval_time':'12:00-14:00'}]});
    home['orders'] = serverOrders!.take(10).toList(); home['orders_has_more'] = true;
    await open(tester, height: 800);
    await tester.tap(find.text('订单').last); await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds: 6));
    expect(calls.where((c) => c.method == 'loadMoreOrders'), isEmpty);
    final list = find.byKey(const ValueKey('school-orders-list'));
    await tester.drag(list, const Offset(0,-700)); await tester.pumpAndSettle();
    expect((home['orders'] as List).length, greaterThanOrEqualTo(20));
    await tester.drag(list, const Offset(0,-1800)); await tester.pumpAndSettle();
    expect((home['orders'] as List).length, 25);
    expect(calls.where((c) => c.method == 'loadMoreOrders').length, 2);
    expect(home['orders_has_more'], false);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('opening a QR order pauses further background appointment time batches', (tester) async {
    final gate = Completer<void>(); firstTimeLookupGate = gate;
    home['orders'] = List.generate(10, (i) => {
      'order_id': 'qr-$i', 'stadium_name': '测试场馆',
      'audit_status_text': '已预约', 'detail': [],
    });
    await open(tester, height: 800);
    await tester.tap(find.text('订单').last); await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'orderTimes').length, 1);
    await tester.tap(find.byKey(const ValueKey('order-qr-0'))); await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'orderEntryPass').length, 1);
    gate.complete(); await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'orderTimes').length, 1);
    await tester.tapAt(const Offset(4,4)); await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'orderTimes').length, 5);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  test('order appointment times include all dates, deduplicate and never use creation time', () {
    expect(orderTimeLines({'created_at': 1, 'booking_times': [
      {'date':'2026-11-15','interval_time':'12:00-14:00'},
      {'date':'2026-11-14','interval_time':'18:30-21:00'},
      {'date':'2026-11-14','interval_time':'18:30-21:00'}]}),
      ['2026-11-14（星期六） 18:30-21:00','2026-11-15（星期日） 12:00-14:00']);
    expect(orderTimeLines({'detail':[{'date':'2026-11-14','interval_time':'12:00-14:00'}]}),
      ['2026-11-14（星期六） 12:00-14:00']);
    expect(orderTimeLines({'created_at':1}), isEmpty);
  });

  for (final layout in [(const Size(375, 800), 2.0), (const Size(844, 390), 1.2)]) {
    testWidgets('appointment date and range fit ${layout.$1} with text scale ${layout.$2}', (tester) async {
      home['orders'] = [{'order_id':'timed','stadium_name':'翔安校区游泳馆','audit_status_text':'已取消',
        'booking_times':[{'date':'2026-11-14','interval_time':'18:30-21:00'}]}];
      tester.view.physicalSize = layout.$1; tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize); addTearDown(tester.view.resetDevicePixelRatio);
      await tester.pumpWidget(MaterialApp(builder: (context, child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(layout.$2), disableAnimations: true), child: child!),
        home: const LocalHomePage()));
      await tester.pumpAndSettle();
      await tester.tap(find.text('订单').last); await tester.pumpAndSettle();
      expect(find.byType(Scrollable), findsOneWidget);
      expect(find.text('2026-11-14（星期六） 18:30-21:00'), findsOneWidget);
      expect(calls.where((c) => c.method == 'orderTimes'), isEmpty);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }

  testWidgets('local messages keep a fixed height and load more inside their own scroll area', (tester) async {
    home['messages'] = List.generate(25, (i) => {'id': '$i', 'text': '测试消息 $i', 'created_at': 1});
    await open(tester);
    final panel = find.byKey(const ValueKey('local-messages-panel'));
    final list = find.byKey(const ValueKey('local-messages-list'));
    expect(tester.getSize(panel).height, 280);
    int count() => tester.widget<ListView>(list).childrenDelegate.estimatedChildCount!;
    expect(count(), 11);
    final outer = find.byType(ListView).first;
    final outerScroll = tester.state<ScrollableState>(find.descendant(of: outer, matching: find.byType(Scrollable)).first);
    final before = outerScroll.position.pixels;
    await tester.drag(list, const Offset(0, -800)); await tester.pumpAndSettle();
    expect(count(), 21);
    await tester.drag(list, const Offset(0, -1200)); await tester.pumpAndSettle();
    expect(count(), 26);
    expect(tester.getSize(panel).height, 280);
    expect(outerScroll.position.pixels, before);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('order cancellation requires confirmation and shows the refreshed state', (tester) async {
    home['orders'] = [{
      'order_id': 'cancel-me', 'stadium_name': '测试场馆', 'audit_status_text': '已预约',
      'booking_times': [{'date': '2026-11-24', 'interval_time': '18:00-19:30'}],
    }];
    await open(tester, height: 800);
    await tester.tap(find.text('订单').last);
    await tester.pumpAndSettle();
    Future<void> openConfirmation() async {
      await tester.tap(find.byKey(const ValueKey('order-cancel-me')));
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('取消预约'));
      await tester.tap(find.text('取消预约'));
      await tester.pumpAndSettle();
    }
    await openConfirmation();
    expect(find.textContaining('学校订单号：cancel-me'), findsOneWidget);
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'cancelOrder'), isEmpty);
    await openConfirmation();
    await tester.tap(find.text('确认取消预约'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'cancelOrder').single.arguments,
      {'id': 'cancel-me', 'confirmed': true});
    expect(find.text('测试场馆 · 已取消'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('order-cancel-me')));
    await tester.pumpAndSettle();
    expect(find.text('取消预约'), findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('long plans and execution records scroll independently', (tester) async {
    home['plans'] = List.generate(20, (i) => {
      'id': 'p$i', 'name': '计划 $i', 'enabled': false, 'repeat': 'WEEKLY',
      'execution_time': '07:00:00', 'venue': {'stadium_name': '测试场馆'},
    });
    home['tasks'] = List.generate(20, (i) => {
      'id': 't$i', 'state': 'FAILED', 'date': '2026-11-23', 'run_at': 1,
      'reason': '测试失败', 'target': {'stadium_name': '测试场馆', 'ranges': []},
    });
    await open(tester, height: 800, width: 375);
    await tester.tap(find.text('计划').last);
    await tester.pumpAndSettle();

    Finder list(String key) => find.byKey(PageStorageKey<String>(key));
    ScrollPosition position(Finder panel) =>
        tester.widget<ListView>(panel).controller!.position;
    final plans = list('local-plans-list');
    final tasks = list('local-execution-list');
    expect(find.byKey(const ValueKey('plan-card-p19')), findsNothing);
    expect(find.byKey(const ValueKey('execution-record-t19')), findsNothing);
    await tester.drag(plans, const Offset(0, -170));
    await tester.pumpAndSettle();
    final planOffset = position(plans).pixels;
    expect(planOffset, greaterThan(0));
    expect(position(tasks).pixels, 0);
    await tester.drag(tasks, const Offset(0, -170));
    await tester.pumpAndSettle();
    expect(position(tasks).pixels, greaterThan(0));
    expect(position(plans).pixels, planOffset);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('deleting a finished record requires confirmation and sends its id only', (tester) async {
    home['tasks'] = [{'id': 'finished', 'state': 'FAILED', 'date': '2026-11-13', 'run_at': 1,
      'reason': '测试失败', 'target': {'stadium_name': '测试场馆', 'ranges': []}}];
    await open(tester);
    await tester.tap(find.text('计划').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('删除执行记录'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'deleteExecutionRecord'), isEmpty);
    await tester.tap(find.byTooltip('删除执行记录'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, '删除'));
    await tester.pumpAndSettle();
    expect(calls.where((c) => c.method == 'deleteExecutionRecord').single.arguments, {'id': 'finished'});
    expect(find.byTooltip('删除执行记录'), findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('compact plan keeps detailed schedules in the sheet', (tester) async {
    await (FontLoader('MaterialIcons')..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'))).load();
    home['plans'] = List.generate(3, (i) => {'id': 'p$i', 'name': '游泳预约计划 ${i + 1}',
      'enabled': false, 'repeat': 'WEEKLY', 'execution_time': '07:00:00',
      'venue': {'stadium_name': '翔安校区游泳馆'},
      'weekdays': {'5': ['12:00-14:00', '18:30-21:00']}});
    final font = Platform.environment['XMU_PREVIEW_FONT'];
    if (font != null) {
      await (FontLoader('PreviewCJK')..addFont(Future.value(
          ByteData.sublistView(File(font).readAsBytesSync())))).load();
    }
    await open(tester, height: 800, width: 375);
    final base = buildTheme();
    final family = font == null ? null : 'PreviewCJK';
    await tester.pumpWidget(MaterialApp(theme: base.copyWith(
        textTheme: base.textTheme.apply(fontFamily: family),
        primaryTextTheme: base.primaryTextTheme.apply(fontFamily: family),
        appBarTheme: base.appBarTheme.copyWith(titleTextStyle: base.appBarTheme.titleTextStyle?.copyWith(fontFamily: family)),
        listTileTheme: base.listTileTheme.copyWith(
          titleTextStyle: base.listTileTheme.titleTextStyle?.copyWith(fontFamily: family),
          subtitleTextStyle: base.listTileTheme.subtitleTextStyle?.copyWith(fontFamily: family)),
        filledButtonTheme: FilledButtonThemeData(style: base.filledButtonTheme.style?.copyWith(
          textStyle: WidgetStatePropertyAll(TextStyle(fontFamily: family, fontSize: 16)))),
        navigationBarTheme: base.navigationBarTheme.copyWith(labelTextStyle:
          WidgetStatePropertyAll(TextStyle(fontFamily: family, fontSize: 13)))),
        home: const RepaintBoundary(key: ValueKey('history-preview'), child: LocalHomePage())));
    await tester.pumpAndSettle();
    await tester.tap(find.text('计划').last);
    await tester.pumpAndSettle();
    expect(tester.getSize(find.byKey(const ValueKey('plan-card-p0'))).height, lessThan(150));
    expect(find.textContaining('星期5：'), findsNothing);
    final output = Platform.environment['XMU_HISTORY_PREVIEW'];
    if (output != null) {
      final boundary = tester.renderObject<RenderRepaintBoundary>(find.byKey(const ValueKey('history-preview')));
      await tester.runAsync(() async {
        final image = await boundary.toImage();
        final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
        final file = File(output)..parent.createSync(recursive: true);
        file.writeAsBytesSync(bytes!.buffer.asUint8List()); image.dispose();
      });
    }
    await tester.tap(find.byKey(const ValueKey('plan-card-p0')));
    await tester.pumpAndSettle();
    expect(find.text('星期5：12:00-14:00 → 18:30-21:00'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
