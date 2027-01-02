import { createApp } from 'vue';
import {
  createIcons,
  ArrowLeft, ArrowUpRight, BadgeCheck, Bell, Bookmark, CalendarDays, Camera, ChevronDown,
  ChevronRight, ChevronUp, CircleCheck, CircleUserRound, CircleX, CloudSun, Copy, Download, Info,
  FileText, Globe, Heart, House, ImagePlus, Images, LoaderCircle, LockKeyhole, LogIn, LogOut,
  MessagesSquare, Pencil, ReceiptText, RefreshCw, Search, Share2, Shield, LayoutGrid, Moon, Check,
  CreditCard, MessageCircle, Wallet,
  Sparkles, SquarePen, SunMoon, TicketCheck, Trash2, UserMinus, UserPlus, UserRound,
  WalletCards, X,
} from 'lucide';
import App from './App.vue';
import { i18n, initializeLocale } from './i18n.js';
import './style.css';
import './personal-home.css';
import './public-author.css';
import './account-center.css';
import './workspace.css';
import './mobile-workspace.css';
import './video.css';
import './entrance/entrance.css';
// The existing templates and dynamically inserted controls use the same browser API.
const icons = {
  ArrowLeft, ArrowUpRight, BadgeCheck, Bell, Bookmark, CalendarDays, Camera, ChevronDown,
  ChevronRight, ChevronUp, CircleCheck, CircleUserRound, CircleX, CloudSun, Copy, Download, Info,
  FileText, Globe, Heart, House, ImagePlus, Images, LoaderCircle, LockKeyhole, LogIn, LogOut,
  MessagesSquare, Pencil, ReceiptText, RefreshCw, Search, Share2, Shield, LayoutGrid, Moon, Check,
  CreditCard, MessageCircle, Wallet,
  Sparkles, SquarePen, SunMoon, TicketCheck, Trash2, UserMinus, UserPlus, UserRound,
  WalletCards, X,
};
Object.assign(window, {
  lucide: { createIcons: (options?: Parameters<typeof createIcons>[0]) => createIcons({ ...options, icons }) }
});
initializeLocale();
createApp(App).use(i18n).mount('#vue-root');
