import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  KeyboardAvoidingView,
  Linking,
  Modal,
  Platform,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

type Member = { userId: number; name: string; upiId: string; role: string; netBalance: number };
type Expense = {
  id: number; title: string; category: string; paidByName: string; totalAmount: number;
  createdAt: string; splits: { userId: number; userName: string; shareAmount: number }[];
};
type DebtEdge = { fromUserId: number; fromUserName: string; toUserId: number; toUserName: string; toUpiId: string; amount: number };
type Settlement = { id: number; payerName: string; payeeName: string; amount: number; status: string; utrNumber?: string };
type Dashboard = {
  groupId: number; groupName: string; totalSpend: number; members: Member[]; expenses: Expense[];
  rawDebts: DebtEdge[]; simplifiedTransfers: DebtEdge[]; settlements: Settlement[];
  categoryTotals: { category: string; totalAmount: number; percentage: number }[];
};

const API_BASE_URL = (process.env.EXPO_PUBLIC_API_BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
const money = (amount: number) => new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(amount || 0);

async function api<T>(path: string, options?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...options,
      headers: { 'Content-Type': 'application/json', ...(options?.headers || {}) },
    });
  } catch {
    throw new Error(`Can't reach ${API_BASE_URL}. Check that Spring Boot is running and set EXPO_PUBLIC_API_BASE_URL to your computer's LAN address for a real phone.`);
  }
  const body = await response.text();
  let data: any = null;
  try { data = body ? JSON.parse(body) : null; } catch { /* handled as plain response */ }
  if (!response.ok) throw new Error(data?.error || `Request failed (${response.status})`);
  return data as T;
}

export default function App() {
  const [groupId, setGroupId] = useState('1');
  const [groupDraft, setGroupDraft] = useState('1');
  const [dashboard, setDashboard] = useState<Dashboard | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState('');
  const [demoMode, setDemoMode] = useState(true);
  const [expenseOpen, setExpenseOpen] = useState(false);
  const [title, setTitle] = useState('');
  const [category, setCategory] = useState('Food');
  const [amount, setAmount] = useState('');
  const [paidBy, setPaidBy] = useState<number | null>(null);
  const [participants, setParticipants] = useState<number[]>([]);
  const [saving, setSaving] = useState(false);

  const loadDashboard = useCallback(async (refresh = false) => {
    if (refresh) setRefreshing(true); else setLoading(true);
    setError('');
    try {
      const data = await api<Dashboard>(`/api/groups/${encodeURIComponent(groupId)}/dashboard`);
      setDashboard(data);
      setPaidBy((current) => current && data.members.some((member) => member.userId === current) ? current : data.members[0]?.userId ?? null);
      setParticipants(data.members.map((member) => member.userId));
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the group.');
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }, [groupId]);

  useEffect(() => { void loadDashboard(); }, [loadDashboard]);

  const netSum = useMemo(() => dashboard?.members.reduce((sum, member) => sum + Number(member.netBalance), 0) ?? 0, [dashboard]);

  async function addExpense() {
    if (!dashboard || !title.trim() || !category.trim() || !paidBy || !Number(amount) || participants.length === 0) {
      Alert.alert('Check the expense', 'Enter a title, category, amount, payer, and at least one participant.');
      return;
    }
    setSaving(true);
    try {
      await api(`/api/groups/${dashboard.groupId}/expenses`, {
        method: 'POST',
        body: JSON.stringify({ paidBy, title: title.trim(), category: category.trim(), totalAmount: Number(amount), participantIds: participants }),
      });
      setExpenseOpen(false); setTitle(''); setAmount('');
      await loadDashboard(true);
    } catch (e) {
      Alert.alert('Could not save expense', e instanceof Error ? e.message : 'Try again.');
    } finally { setSaving(false); }
  }

  async function settle(edge: DebtEdge) {
    try {
      const pending = await api<Settlement>('/api/settlements', {
        method: 'POST',
        body: JSON.stringify({ groupId: dashboard?.groupId, payerId: edge.fromUserId, payeeId: edge.toUserId, amount: edge.amount }),
      });
      await loadDashboard(true);
      if (demoMode) {
        Alert.alert('Demo settlement created', `${edge.fromUserName} → ${edge.toUserName}: ${money(edge.amount)}. You can confirm it in the Settlements section.`);
      } else {
        const upi = `upi://pay?${new URLSearchParams({ pa: edge.toUpiId, pn: edge.toUserName, am: Number(edge.amount).toFixed(2), cu: 'INR', tn: `ZeroSum settlement ${pending.id}` }).toString()}`;
        try {
          await Linking.openURL(upi);
        } catch {
          Alert.alert('Pending settlement created', 'No UPI app could open this payment link. The pending settlement is still listed in ZeroSum.');
        }
      }
    } catch (e) {
      Alert.alert('Could not start settlement', e instanceof Error ? e.message : 'Try again.');
    }
  }

  async function confirmSettlement(id: number) {
    try {
      await api(`/api/settlements/${id}/confirm`, { method: 'POST', body: JSON.stringify({}) });
      await loadDashboard(true);
    } catch (e) {
      Alert.alert('Could not confirm settlement', e instanceof Error ? e.message : 'Try again.');
    }
  }

  const toggleParticipant = (id: number) => setParticipants((current) => current.includes(id) ? current.filter((x) => x !== id) : [...current, id]);

  return (
    <View style={styles.screen}>
      <StatusBar style="light" />
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => loadDashboard(true)} tintColor={colors.mint} />}
        keyboardShouldPersistTaps="handled"
      >
        <View style={styles.header}>
          <View><Text style={styles.brand}>ZeroSum</Text><Text style={styles.subBrand}>Shared expenses, settled simply</Text></View>
          <Pressable style={[styles.modePill, demoMode && styles.modePillActive]} onPress={() => setDemoMode((value) => !value)}>
            <Text style={styles.modeText}>{demoMode ? 'DEMO' : 'UPI'}</Text>
          </Pressable>
        </View>

        <View style={styles.groupRow}>
          <View style={{ flex: 1 }}><Text style={styles.eyebrow}>YOUR GROUP</Text><Text style={styles.groupName}>{dashboard?.groupName || 'Loading group…'}</Text></View>
          <TextInput value={groupDraft} onChangeText={setGroupDraft} keyboardType="number-pad" style={styles.groupInput} accessibilityLabel="Group ID" />
          <Pressable style={styles.refreshButton} onPress={() => { if (/^[1-9]\d*$/.test(groupDraft)) setGroupId(groupDraft); else Alert.alert('Invalid group ID', 'Enter a positive whole number.'); }}><Text style={styles.refreshText}>↻</Text></Pressable>
        </View>

        {error ? <View style={styles.errorBox}><Text style={styles.errorTitle}>Can’t connect</Text><Text style={styles.errorText}>{error}</Text></View> : null}
        {loading && !dashboard ? <ActivityIndicator size="large" color={colors.mint} style={{ marginTop: 50 }} /> : null}
        {dashboard ? <>
          <View style={styles.heroCard}>
            <Text style={styles.eyebrow}>TOTAL GROUP SPEND</Text>
            <Text style={styles.heroAmount}>{money(dashboard.totalSpend)}</Text>
            <View style={styles.heroBottom}><Text style={styles.heroMeta}>{dashboard.expenses.length} expenses</Text><Text style={styles.heroMeta}>{dashboard.members.length} members</Text><Text style={[styles.heroMeta, styles.good]}>{Math.abs(netSum) < 0.01 ? 'Balanced ✓' : 'Check balances'}</Text></View>
          </View>

          <View style={styles.sectionHeading}><Text style={styles.sectionTitle}>People</Text><Text style={styles.sectionNote}>Net balance</Text></View>
          <View style={styles.panel}>{dashboard.members.map((member) => {
            const balance = Number(member.netBalance);
            return <View key={member.userId} style={styles.memberRow}>
              <View style={styles.avatar}><Text style={styles.avatarText}>{member.name.slice(0, 1).toUpperCase()}</Text></View>
              <View style={{ flex: 1 }}><Text style={styles.memberName}>{member.name}</Text><Text style={styles.memberHint}>{balance > 0.005 ? 'gets back' : balance < -0.005 ? 'owes' : 'settled'}</Text></View>
              <Text style={[styles.amount, balance > 0 ? styles.good : balance < 0 ? styles.bad : styles.muted]}>{balance > 0 ? '+' : ''}{money(balance)}</Text>
            </View>;
          })}</View>

          <View style={styles.sectionHeading}><Text style={styles.sectionTitle}>Simplified transfers</Text><Text style={styles.sectionNote}>{dashboard.rawDebts.length} IOUs → {dashboard.simplifiedTransfers.length} payments</Text></View>
          <View style={styles.stack}>{dashboard.simplifiedTransfers.length ? dashboard.simplifiedTransfers.map((edge, index) => <View key={`${edge.fromUserId}-${edge.toUserId}-${index}`} style={styles.transferCard}>
            <View style={{ flex: 1 }}><Text style={styles.transferNames}>{edge.fromUserName} <Text style={styles.arrow}>→</Text> {edge.toUserName}</Text><Text style={styles.memberHint}>{money(edge.amount)}</Text></View>
            <Pressable style={styles.smallButton} onPress={() => settle(edge)}><Text style={styles.smallButtonText}>{demoMode ? 'Settle' : 'Pay'}</Text></Pressable>
          </View>) : <Text style={styles.emptyText}>Everyone is settled up.</Text>}</View>

          <View style={styles.sectionHeading}><Text style={styles.sectionTitle}>Recent expenses</Text><Pressable onPress={() => { setParticipants(dashboard.members.map((m) => m.userId)); setExpenseOpen(true); }}><Text style={styles.link}>+ Add expense</Text></Pressable></View>
          <View style={styles.stack}>{dashboard.expenses.slice(0, 8).map((expense) => <View key={expense.id} style={styles.expenseCard}>
            <View style={styles.expenseIcon}><Text style={styles.expenseIconText}>{expense.category.slice(0, 1).toUpperCase()}</Text></View>
            <View style={{ flex: 1 }}><Text style={styles.memberName}>{expense.title}</Text><Text style={styles.memberHint}>{expense.category} · paid by {expense.paidByName}</Text></View>
            <Text style={styles.amount}>{money(expense.totalAmount)}</Text>
          </View>)}</View>

          <View style={styles.sectionHeading}><Text style={styles.sectionTitle}>Settlements</Text><Text style={styles.sectionNote}>{dashboard.settlements.length}</Text></View>
          <View style={styles.stack}>{dashboard.settlements.length ? dashboard.settlements.slice(0, 5).map((item) => <View key={item.id} style={styles.transferCard}>
            <View style={{ flex: 1 }}><Text style={styles.transferNames}>{item.payerName} → {item.payeeName}</Text><Text style={styles.memberHint}>{money(item.amount)} · {item.status.toLowerCase()}</Text></View>
            {item.status === 'PENDING' && demoMode ? <Pressable style={styles.smallButton} onPress={() => confirmSettlement(item.id)}><Text style={styles.smallButtonText}>Confirm demo</Text></Pressable> : null}
          </View>) : <Text style={styles.emptyText}>No settlements yet.</Text>}</View>
          <Text style={styles.footer}>Demo payments are simulated. ZeroSum does not verify UPI transactions.</Text>
        </> : null}
      </ScrollView>

      <Pressable style={styles.fab} onPress={() => { if (!dashboard) return; setParticipants(dashboard.members.map((m) => m.userId)); setExpenseOpen(true); }}><Text style={styles.fabText}>＋</Text></Pressable>

      <Modal visible={expenseOpen} animationType="slide" presentationStyle="pageSheet" onRequestClose={() => setExpenseOpen(false)}>
        <KeyboardAvoidingView style={styles.modalScreen} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
          <ScrollView contentContainerStyle={styles.modalContent} keyboardShouldPersistTaps="handled">
            <View style={styles.modalHeader}><Text style={styles.sectionTitle}>Add expense</Text><Pressable onPress={() => setExpenseOpen(false)}><Text style={styles.link}>Close</Text></Pressable></View>
            <Text style={styles.fieldLabel}>WHAT WAS IT?</Text><TextInput value={title} onChangeText={setTitle} placeholder="e.g. Dinner" placeholderTextColor={colors.dim} style={styles.input} />
            <Text style={styles.fieldLabel}>CATEGORY</Text><TextInput value={category} onChangeText={setCategory} placeholder="Food" placeholderTextColor={colors.dim} style={styles.input} />
            <Text style={styles.fieldLabel}>AMOUNT (₹)</Text><TextInput value={amount} onChangeText={setAmount} keyboardType="decimal-pad" placeholder="0.00" placeholderTextColor={colors.dim} style={styles.input} />
            <Text style={styles.fieldLabel}>PAID BY</Text>
            <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.chipRow}>{dashboard?.members.map((member) => <Pressable key={member.userId} style={[styles.chip, paidBy === member.userId && styles.chipSelected]} onPress={() => setPaidBy(member.userId)}><Text style={[styles.chipText, paidBy === member.userId && styles.chipTextSelected]}>{member.name.split(' ')[0]}</Text></Pressable>)}</ScrollView>
            <Text style={styles.fieldLabel}>SPLIT EQUALLY BETWEEN</Text>
            <View style={styles.panel}>{dashboard?.members.map((member) => <Pressable key={member.userId} style={styles.checkRow} onPress={() => toggleParticipant(member.userId)}><Text style={styles.checkName}>{participants.includes(member.userId) ? '☑' : '□'}  {member.name}</Text></Pressable>)}</View>
            <Text style={styles.memberHint}>Mobile currently supports equal splits. Use the web dashboard for custom amounts.</Text>
            <Pressable style={[styles.primaryButton, saving && { opacity: 0.6 }]} disabled={saving} onPress={addExpense}><Text style={styles.primaryButtonText}>{saving ? 'Saving…' : 'Save expense'}</Text></Pressable>
          </ScrollView>
        </KeyboardAvoidingView>
      </Modal>
    </View>
  );
}

const colors = { bg: '#0B101B', panel: '#121A2B', raised: '#182238', line: '#263248', text: '#E7EEF8', muted: '#94A3B8', dim: '#64748B', mint: '#34D399', blue: '#7DD3FC', red: '#FDA4AF' };
const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: colors.bg }, content: { padding: 20, paddingTop: 58, paddingBottom: 110, gap: 12 },
  header: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 }, brand: { color: colors.text, fontSize: 28, fontWeight: '800', letterSpacing: -0.8 }, subBrand: { color: colors.muted, fontSize: 12, marginTop: 2 },
  modePill: { borderWidth: 1, borderColor: colors.line, backgroundColor: colors.raised, borderRadius: 20, paddingHorizontal: 14, paddingVertical: 8 }, modePillActive: { borderColor: '#168A68', backgroundColor: '#12382E' }, modeText: { color: colors.mint, fontSize: 11, fontWeight: '800', letterSpacing: 1 },
  groupRow: { flexDirection: 'row', alignItems: 'center', gap: 8, marginBottom: 4 }, eyebrow: { color: colors.muted, fontSize: 10, fontWeight: '800', letterSpacing: 1.3 }, groupName: { color: colors.text, fontSize: 17, fontWeight: '700', marginTop: 3 }, groupInput: { backgroundColor: colors.panel, color: colors.text, borderWidth: 1, borderColor: colors.line, borderRadius: 10, paddingHorizontal: 12, width: 58, textAlign: 'center', height: 42 }, refreshButton: { width: 42, height: 42, alignItems: 'center', justifyContent: 'center', borderRadius: 10, backgroundColor: colors.raised }, refreshText: { color: colors.blue, fontSize: 25 },
  heroCard: { backgroundColor: colors.panel, borderColor: colors.line, borderWidth: 1, borderRadius: 20, padding: 20, marginVertical: 4 }, heroAmount: { color: colors.text, fontSize: 36, fontWeight: '800', marginTop: 7, letterSpacing: -1 }, heroBottom: { flexDirection: 'row', justifyContent: 'space-between', marginTop: 14, borderTopWidth: 1, borderTopColor: colors.line, paddingTop: 13 }, heroMeta: { color: colors.muted, fontSize: 11, fontWeight: '600' },
  sectionHeading: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', marginTop: 17, marginBottom: 1 }, sectionTitle: { color: colors.text, fontSize: 17, fontWeight: '700' }, sectionNote: { color: colors.muted, fontSize: 11 }, panel: { backgroundColor: colors.panel, borderWidth: 1, borderColor: colors.line, borderRadius: 16, paddingHorizontal: 14 }, memberRow: { flexDirection: 'row', alignItems: 'center', paddingVertical: 12, borderBottomWidth: 1, borderBottomColor: '#202B3D', gap: 10 }, avatar: { width: 36, height: 36, alignItems: 'center', justifyContent: 'center', borderRadius: 12, backgroundColor: '#1F314A' }, avatarText: { color: colors.blue, fontWeight: '800' }, memberName: { color: colors.text, fontSize: 13, fontWeight: '700' }, memberHint: { color: colors.muted, fontSize: 11, marginTop: 3 }, amount: { color: colors.text, fontWeight: '700', fontSize: 13 }, good: { color: colors.mint }, bad: { color: colors.red }, muted: { color: colors.muted },
  stack: { gap: 8 }, transferCard: { flexDirection: 'row', alignItems: 'center', backgroundColor: colors.panel, borderRadius: 14, padding: 13, borderWidth: 1, borderColor: colors.line }, transferNames: { color: colors.text, fontSize: 13, fontWeight: '700' }, arrow: { color: colors.mint }, smallButton: { backgroundColor: '#12382E', paddingHorizontal: 12, paddingVertical: 9, borderRadius: 10, borderWidth: 1, borderColor: '#18634D' }, smallButtonText: { color: colors.mint, fontSize: 11, fontWeight: '800' }, emptyText: { color: colors.muted, backgroundColor: colors.panel, borderRadius: 12, padding: 15, fontSize: 12 },
  expenseCard: { flexDirection: 'row', alignItems: 'center', gap: 10, backgroundColor: colors.panel, borderRadius: 14, padding: 12, borderWidth: 1, borderColor: colors.line }, expenseIcon: { width: 38, height: 38, alignItems: 'center', justifyContent: 'center', borderRadius: 12, backgroundColor: '#273149' }, expenseIconText: { color: colors.blue, fontWeight: '800' }, link: { color: colors.mint, fontSize: 12, fontWeight: '800' }, footer: { color: colors.dim, textAlign: 'center', fontSize: 10, marginTop: 20 }, fab: { position: 'absolute', right: 20, bottom: 22, backgroundColor: colors.mint, height: 58, width: 58, borderRadius: 20, alignItems: 'center', justifyContent: 'center', elevation: 7 }, fabText: { color: '#072219', fontSize: 30, lineHeight: 34 },
  errorBox: { backgroundColor: '#351D2B', borderWidth: 1, borderColor: '#7F334C', borderRadius: 14, padding: 14, marginTop: 8 }, errorTitle: { color: colors.red, fontSize: 14, fontWeight: '800' }, errorText: { color: colors.text, fontSize: 12, marginTop: 5, lineHeight: 18 },
  modalScreen: { flex: 1, backgroundColor: colors.bg }, modalContent: { padding: 20, paddingTop: 28, paddingBottom: 40, gap: 11 }, modalHeader: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8 }, fieldLabel: { color: colors.muted, fontSize: 10, fontWeight: '800', letterSpacing: 1, marginTop: 9 }, input: { color: colors.text, backgroundColor: colors.panel, borderWidth: 1, borderColor: colors.line, borderRadius: 12, paddingHorizontal: 14, paddingVertical: 12, fontSize: 15 }, chipRow: { gap: 8 }, chip: { paddingHorizontal: 13, paddingVertical: 9, borderRadius: 18, backgroundColor: colors.raised, borderWidth: 1, borderColor: colors.line }, chipSelected: { backgroundColor: '#12382E', borderColor: '#168A68' }, chipText: { color: colors.muted, fontSize: 12, fontWeight: '700' }, chipTextSelected: { color: colors.mint }, checkRow: { paddingVertical: 11, borderBottomColor: '#202B3D', borderBottomWidth: 1 }, checkName: { color: colors.text, fontSize: 13, fontWeight: '600' }, primaryButton: { alignItems: 'center', backgroundColor: colors.mint, borderRadius: 13, paddingVertical: 15, marginTop: 12 }, primaryButtonText: { color: '#072219', fontWeight: '900', fontSize: 14 },
});
